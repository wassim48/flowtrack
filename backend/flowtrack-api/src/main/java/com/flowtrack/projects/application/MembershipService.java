package com.flowtrack.projects.application;

import com.flowtrack.events.OutboxTraceContext;

import com.flowtrack.projects.domain.*;
import com.flowtrack.projects.persistence.*;
import com.flowtrack.users.UserRepository;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import java.util.List;
import java.util.UUID;

@Service
public class MembershipService {
    private final ProjectMemberRepository members;
    private final ProjectRepository projects;
    private final UserRepository users;
    private final com.flowtrack.issues.persistence.IssueRepository issues;
    private final com.flowtrack.events.IssueEvents events;
    private final org.springframework.jdbc.core.JdbcTemplate db;
    private final tools.jackson.databind.ObjectMapper json;

    public MembershipService(ProjectMemberRepository members, ProjectRepository projects, UserRepository users,com.flowtrack.issues.persistence.IssueRepository issues,
                             com.flowtrack.events.IssueEvents events,org.springframework.jdbc.core.JdbcTemplate db,
                             tools.jackson.databind.ObjectMapper json) {
        this.members = members;
        this.projects = projects;
        this.users = users;
        this.issues=issues;this.events=events;this.db=db;this.json=json;
    }

    public record Member(long id, String name, ProjectRole role, boolean currentUser) {}

    private ProjectMember membership(long projectId, Jwt jwt) {
        return users.findByKeycloakId(UUID.fromString(jwt.getSubject()))
                .flatMap(user -> members.findByProject_IdAndUser_Id(projectId, user.getId()))
                .orElseThrow(() -> new AccessDeniedException("Project membership required"));
    }

    @Transactional(readOnly = true)
    public List<Member> list(long projectId, Jwt jwt) {
        var current = membership(projectId, jwt).getUser().getId();
        return members.findByProject_Id(projectId).stream()
                .map(m -> new Member(m.getUser().getId(), m.getUser().getDisplayName(),
                        m.getRole(), current.equals(m.getUser().getId())))
                .sorted(java.util.Comparator.comparing(Member::name).thenComparingLong(Member::id)).toList();
    }

    private ProjectMember administrator(long project,Jwt actor) {
        projects.findByIdForUpdate(project).orElseThrow(()->new ResponseStatusException(HttpStatus.NOT_FOUND,"Project not found"));
        var member=membership(project,actor);
        if(member.getRole()!=ProjectRole.PROJECT_ADMIN)throw new AccessDeniedException("Project administrator required");
        return member;
    }

    private ProjectMember target(long project,long user,ProjectRole expected) {
        var member=members.findByProject_IdAndUser_Id(project,user)
                .orElseThrow(()->new ResponseStatusException(HttpStatus.NOT_FOUND,"Member not found"));
        if(member.getRole()!=expected)throw new ResponseStatusException(HttpStatus.CONFLICT,"Membership changed. Reload before retrying.");
        return member;
    }

    private void protectLastAdmin(long project,ProjectMember target) {
        if(target.getRole()==ProjectRole.PROJECT_ADMIN && members.countByProject_IdAndRole(project,ProjectRole.PROJECT_ADMIN)<=1)
            throw new ResponseStatusException(HttpStatus.CONFLICT,"Keep at least one project administrator");
    }

    private void unassign(long project,long user,Jwt actor) {
        var assigned=issues.findByProject_IdAndAssignee_Id(project,user);
        assigned.forEach(issue->issue.assignTo(null));
        issues.flush();
        assigned.forEach(issue->events.assigned(issue,actor,user));
    }

    @Transactional
    public Member changeRole(long project,long user,ProjectRole expected,ProjectRole role,Jwt actor) {
        var admin=administrator(project,actor);
        var target=target(project,user,expected);
        if(expected==role)return new Member(user,target.getUser().getDisplayName(),role,user==admin.getUser().getId());
        if(role!=ProjectRole.PROJECT_ADMIN)protectLastAdmin(project,target);
        if(role==ProjectRole.VIEWER)unassign(project,user,actor);
        target.changeRole(role);
        members.flush();
        changed(project,admin.getUser().getId(),user,"ROLE_CHANGED",role);
        return new Member(user,target.getUser().getDisplayName(),role,user==admin.getUser().getId());
    }

    @Transactional
    public void remove(long project,long user,ProjectRole expected,Jwt actor) {
        var admin=administrator(project,actor);
        var target=target(project,user,expected);
        protectLastAdmin(project,target);
        unassign(project,user,actor);
        members.delete(target);
        members.flush();
        changed(project,admin.getUser().getId(),user,"MEMBER_REMOVED",expected);
    }

    private void changed(long project,long actor,long target,String type,ProjectRole role) {
        var id=UUID.randomUUID();
        var data=json.createObjectNode().put("userId",target).put("role",role.name());
        var event=json.createObjectNode().put("eventId",id.toString()).put("eventType",type).put("schemaVersion",1)
                .put("aggregateType","MEMBERSHIP").put("aggregateId",Long.toString(target))
                .put("projectId",Long.toString(project)).put("actorId",Long.toString(actor))
                .put("occurredAt",java.time.OffsetDateTime.now().toString()).set("data",data);
        db.update("INSERT INTO outbox_events(event_id,project_id,topic,envelope,trace_parent) VALUES(?,?,?,?::jsonb,?)",
                id,project,"flowtrack.membership.events",event.toString(),OutboxTraceContext.capture());
    }

    @Transactional
    public Member add(long projectId, String email, ProjectRole role, Jwt jwt) {
        var admin=administrator(projectId,jwt);
        var project = projects.getReferenceById(projectId);
        var matches = users.findByEmailIgnoreCaseAndActiveTrue(email.trim());
        if (matches.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Unknown user");
        if (matches.size() != 1) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Ambiguous email");
        var user = matches.get(0);
        if (members.existsByProject_IdAndUser_Id(projectId, user.getId()))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Already a project member");
        members.save(new ProjectMember(project, user, role));
        changed(projectId,admin.getUser().getId(),user.getId(),"MEMBER_ADDED",role);
        return new Member(user.getId(), user.getDisplayName(), role, false);
    }
}
