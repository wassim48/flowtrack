package com.flowtrack.sprints;

import tools.jackson.databind.ObjectMapper;
import com.flowtrack.events.OutboxTraceContext;
import com.flowtrack.projects.domain.ProjectRole;
import com.flowtrack.projects.persistence.ProjectMemberRepository;
import com.flowtrack.projects.persistence.ProjectRepository;
import com.flowtrack.users.UserRepository;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.HttpStatus;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.*;

@Service
public class SprintService {
    public record Sprint(long id,String name,String goal,String state,LocalDate startDate,LocalDate endDate,
                         OffsetDateTime completedAt,long version) {}
    public record Item(long issueNumber,String issueKey,String title,String status,long version,Integer storyPoints) {}
    private final JdbcTemplate db;
    private final ProjectRepository projects;
    private final ProjectMemberRepository members;
    private final UserRepository users;
    private final ObjectMapper json;

    public SprintService(JdbcTemplate db,ProjectRepository projects,ProjectMemberRepository members,
                         UserRepository users,ObjectMapper json) {
        this.db=db;this.projects=projects;this.members=members;this.users=users;this.json=json;
    }

    private long access(long project,Jwt actor,boolean admin) {
        var member=users.findByKeycloakId(UUID.fromString(actor.getSubject()))
                .flatMap(u->members.findByProject_IdAndUser_Id(project,u.getId()))
                .orElseThrow(()->new AccessDeniedException("Project membership required"));
        if(admin && member.getRole()!=ProjectRole.PROJECT_ADMIN)
            throw new AccessDeniedException("Project administrator required");
        return member.getUser().getId();
    }

    private Sprint find(long project,long id) {
        return db.query("SELECT * FROM sprints WHERE project_id=? AND id=?",(rs,n)->new Sprint(
                rs.getLong("id"),rs.getString("name"),rs.getString("goal"),rs.getString("state"),
                rs.getObject("start_date",LocalDate.class),rs.getObject("end_date",LocalDate.class),
                rs.getObject("completed_at",OffsetDateTime.class),rs.getLong("version")),project,id).stream()
                .findFirst().orElseThrow(()->new ResponseStatusException(HttpStatus.NOT_FOUND,"Sprint not found"));
    }

    private Sprint writable(long project,long id,long version,Jwt actor) {
        projects.findByIdForUpdate(project).orElseThrow();
        access(project,actor,true);
        var sprint=find(project,id);
        if(sprint.version()!=version) throw conflict("Sprint changed. Reload before retrying.");
        return sprint;
    }

    private ResponseStatusException conflict(String message) {
        return new ResponseStatusException(HttpStatus.CONFLICT,message);
    }

    @Transactional(readOnly=true)
    public List<Sprint> list(long project,Jwt actor) {
        access(project,actor,false);
        return db.queryForList("SELECT id FROM sprints WHERE project_id=? ORDER BY id DESC",Long.class,project)
                .stream().map(id->find(project,id)).toList();
    }

    @Transactional
    public Sprint create(long project,String name,String goal,LocalDate start,LocalDate end,Jwt actor) {
        projects.findByIdForUpdate(project).orElseThrow();
        long author=access(project,actor,true);
        if(name.isBlank() || end.isBefore(start))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Invalid name or date range");
        long id=db.queryForObject("INSERT INTO sprints(project_id,name,goal,start_date,end_date) VALUES(?,?,?,?,?) RETURNING id",
                Long.class,project,name.trim(),goal==null?"":goal,start,end);
        event(project,id,author,"SPRINT_CREATED",Map.of("name",name.trim()));
        return find(project,id);
    }

    @Transactional(readOnly=true)
    public List<Item> contents(long project,long id,Jwt actor) {
        access(project,actor,false);
        var sprint=find(project,id);
        if(sprint.state().equals("COMPLETED"))
            return db.query("SELECT issue_key,title,status,story_points FROM sprint_results WHERE sprint_id=? ORDER BY issue_key",
                    (rs,n)->new Item(0,rs.getString(1),rs.getString(2),rs.getString(3),0,rs.getObject(4,Integer.class)),id);
        return db.query("""
                SELECT i.issue_number,p.project_key||'-'||i.issue_number,i.title,i.status,i.version,i.story_points
                FROM sprint_issues si JOIN issues i ON i.id=si.issue_id JOIN projects p ON p.id=i.project_id
                WHERE si.sprint_id=? ORDER BY si.ordering,i.id
                """,(rs,n)->new Item(rs.getLong(1),rs.getString(2),rs.getString(3),rs.getString(4),rs.getLong(5),rs.getObject(6,Integer.class)),id);
    }

    @Transactional(readOnly=true)
    public List<Item> backlog(long project,Jwt actor) {
        access(project,actor,false);
        return db.query("""
                SELECT i.issue_number,p.project_key||'-'||i.issue_number,i.title,i.status,i.version,i.story_points
                FROM issues i JOIN projects p ON p.id=i.project_id WHERE i.project_id=? AND i.status<>'DONE'
                AND NOT EXISTS(SELECT 1 FROM sprint_issues si WHERE si.issue_id=i.id) ORDER BY i.issue_number
                """,(rs,n)->new Item(rs.getLong(1),rs.getString(2),rs.getString(3),rs.getString(4),rs.getLong(5),rs.getObject(6,Integer.class)),project);
    }

    @Transactional
    public Sprint plan(long project,long id,long number,long sprintVersion,long issueVersion,boolean remove,Jwt actor) {
        var sprint=writable(project,id,sprintVersion,actor);
        if(sprint.state().equals("COMPLETED")) throw conflict("Completed sprint is immutable");
        var issue=db.queryForList("SELECT id,version,status FROM issues WHERE project_id=? AND issue_number=?",project,number);
        if(issue.isEmpty())throw new ResponseStatusException(HttpStatus.NOT_FOUND,"Issue not found");
        var row=issue.get(0);
        if(((Number)row.get("version")).longValue()!=issueVersion)throw conflict("Issue changed");
        long issueId=((Number)row.get("id")).longValue();
        if(remove) {
            if(db.update("DELETE FROM sprint_issues WHERE sprint_id=? AND issue_id=?",id,issueId)==0)
                throw conflict("Issue is no longer in this sprint");
        } else {
            if(row.get("status").equals("DONE"))throw conflict("Completed issues cannot be planned");
            if(!db.queryForList("SELECT issue_id FROM sprint_issues WHERE issue_id=?",Long.class,issueId).isEmpty())
                throw conflict("Issue already belongs to a sprint");
            db.update("INSERT INTO sprint_issues(sprint_id,issue_id,project_id,ordering) VALUES(?,?,?,?)",id,issueId,project,number);
        }
        db.update("UPDATE sprints SET version=version+1 WHERE id=?",id);
        event(project,id,access(project,actor,true),remove?"ISSUE_REMOVED_FROM_SPRINT":"ISSUE_ADDED_TO_SPRINT",
                Map.of("issueId",issueId,"issueNumber",number));
        return find(project,id);
    }

    @Transactional
    public Sprint start(long project,long id,long version,Jwt actor) {
        var sprint=writable(project,id,version,actor);
        if(!sprint.state().equals("PLANNED"))throw conflict("Only planned sprints can start");
        if(db.queryForObject("SELECT count(*) FROM sprints WHERE project_id=? AND state='ACTIVE'",Long.class,project)>0)
            throw conflict("Another sprint is active");
        db.update("UPDATE sprints SET state='ACTIVE',started_at=now(),version=version+1 WHERE id=?",id);
        event(project,id,access(project,actor,true),"SPRINT_STARTED",Map.of("name",sprint.name()));
        return find(project,id);
    }

    @Transactional
    public Sprint complete(long project,long id,long version,String destination,Long target,Jwt actor) {
        var sprint=writable(project,id,version,actor);
        if(!sprint.state().equals("ACTIVE"))throw conflict("Only active sprints can complete");
        if(!Set.of("BACKLOG","SPRINT").contains(destination) || destination.equals("SPRINT") && target==null)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Choose backlog or a planned sprint");
        if(destination.equals("SPRINT") && !find(project,target).state().equals("PLANNED"))
            throw conflict("Target sprint must be planned");
        db.update("""
                INSERT INTO sprint_results(sprint_id,issue_key,title,status,story_points)
                SELECT ?,p.project_key||'-'||i.issue_number,i.title,i.status,i.story_points FROM sprint_issues si
                JOIN issues i ON i.id=si.issue_id JOIN projects p ON p.id=i.project_id WHERE si.sprint_id=?
                """,id,id);
        long total=db.queryForObject("SELECT count(*) FROM sprint_results WHERE sprint_id=?",Long.class,id);
        long done=db.queryForObject("SELECT count(*) FROM sprint_results WHERE sprint_id=? AND status='DONE'",Long.class,id);
        if(destination.equals("SPRINT")) {
            db.update("""
                    UPDATE sprint_issues si SET sprint_id=? FROM issues i
                    WHERE si.sprint_id=? AND i.id=si.issue_id AND i.status<>'DONE'
                    """,target,id);
            db.update("UPDATE sprints SET version=version+1 WHERE id=?",target);
        }
        db.update("DELETE FROM sprint_issues WHERE sprint_id=?",id);
        db.update("UPDATE sprints SET state='COMPLETED',completed_at=now(),version=version+1 WHERE id=?",id);
        event(project,id,access(project,actor,true),"SPRINT_COMPLETED",
                Map.of("completed",done,"incomplete",total-done,"destination",destination,"targetSprintId",target==null?0:target));
        return find(project,id);
    }

    private void event(long project,long sprint,long actor,String type,Map<String,?> data) {
        var id=UUID.randomUUID();
        var envelope=json.createObjectNode().put("eventId",id.toString()).put("eventType",type)
                .put("schemaVersion",1).put("aggregateType","SPRINT").put("aggregateId",Long.toString(sprint))
                .put("projectId",Long.toString(project)).put("actorId",Long.toString(actor))
                .put("occurredAt",OffsetDateTime.now().toString()).set("data",json.valueToTree(data));
        db.update("INSERT INTO outbox_events(event_id,project_id,topic,envelope,trace_parent) VALUES(?,?,?,?::jsonb,?)",
                id,project,"flowtrack.sprint.events",envelope.toString(),OutboxTraceContext.capture());
    }
}