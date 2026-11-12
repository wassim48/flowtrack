package com.flowtrack.sprints;

import com.flowtrack.issues.application.IssueService;
import com.flowtrack.issues.api.dto.MoveIssueRequest;
import com.flowtrack.issues.domain.IssueStatus;
import com.flowtrack.issues.domain.IssueType;
import com.flowtrack.projects.application.ProjectService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import java.time.LocalDate;
import java.util.UUID;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
@Testcontainers
class SprintIntegrationTest {
    @Container static PostgreSQLContainer<?> postgres=new PostgreSQLContainer<>("postgres:16-alpine");
    @DynamicPropertySource static void config(DynamicPropertyRegistry r){
        r.add("spring.datasource.url",postgres::getJdbcUrl);
        r.add("spring.datasource.username",postgres::getUsername);
        r.add("spring.datasource.password",postgres::getPassword);
    }
    @Autowired SprintService sprints;
    @Autowired ProjectService projects;
    @Autowired IssueService issues;
    @Autowired JdbcTemplate db;
    @Autowired com.flowtrack.projects.application.MembershipService memberships;

    Jwt actor(){
        String id=UUID.randomUUID().toString();
        return Jwt.withTokenValue("test").header("alg","none").subject(id).claim("email",id+"@test.local").build();
    }
    long project(Jwt user){
        return projects.createProject("S"+UUID.randomUUID().toString().replace("-","").substring(0,8).toUpperCase(),"Sprints",null,user).getId();
    }
    SprintService.Sprint sprint(long project,Jwt user){
        return sprints.create(project,"Sprint 1","Connexion",LocalDate.of(2026,11,12),LocalDate.of(2026,11,26),user);
    }

    @Test void completedSprintKeepsSnapshotAndReturnsUnfinishedToBacklog(){
        var user=actor();long project=project(user);
        var first=issues.createIssue(project,"Finished",null,IssueType.TASK,null,null,null,8,user);
        var second=issues.createIssue(project,"Pending",null,IssueType.TASK,null,null,null,3,user);
        var sprint=sprint(project,user);
        sprint=sprints.plan(project,sprint.id(),1,sprint.version(),first.getVersion(),false,user);
        sprint=sprints.plan(project,sprint.id(),2,sprint.version(),second.getVersion(),false,user);
        sprint=sprints.start(project,sprint.id(),sprint.version(),user);
        issues.move(project,1L,new MoveIssueRequest(0L,IssueStatus.IN_PROGRESS),user);
        issues.move(project,1L,new MoveIssueRequest(1L,IssueStatus.REVIEW),user);
        issues.move(project,1L,new MoveIssueRequest(2L,IssueStatus.DONE),user);
        sprint=sprints.complete(project,sprint.id(),sprint.version(),"BACKLOG",null,user);
        assertEquals("COMPLETED",sprint.state());
        assertNotNull(sprint.completedAt());
        issues.edit(project,1L,new com.flowtrack.issues.api.dto.EditIssueRequest(3L,null,null,null,null,
                new com.flowtrack.issues.api.dto.EditIssueRequest.Planning(null,13),null),user);
        assertEquals(java.util.List.of(8,3),sprints.contents(project,sprint.id(),user).stream().map(i->i.storyPoints()).toList());
        assertEquals(2,sprints.contents(project,sprint.id(),user).size());
        assertEquals(java.util.List.of("Pending"),sprints.backlog(project,user).stream().map(i->i.title()).toList());
        issues.delete(project,2L,0,user);
        assertEquals(2,sprints.contents(project,sprint.id(),user).size());
        assertEquals(1,db.queryForObject("""
                SELECT count(*) FROM outbox_events WHERE project_id=? AND envelope->>'eventType'='SPRINT_COMPLETED'
                AND envelope->'data'->>'completed'='1' AND envelope->'data'->>'incomplete'='1'
                """,Integer.class,project));
    }

    @Test void carriesUnfinishedIntoNextPlannedSprintAndRejectsStaleOperations(){
        var user=actor();long project=project(user);
        issues.createIssue(project,"Carry",null,IssueType.BUG,user);
        var first=sprint(project,user);var next=sprint(project,user);
        var planned=sprints.plan(project,first.id(),1,0,0,false,user);
        assertThrows(ResponseStatusException.class,()->sprints.start(project,first.id(),0,user));
        var active=sprints.start(project,first.id(),planned.version(),user);
        sprints.complete(project,first.id(),active.version(),"SPRINT",next.id(),user);
        assertEquals(1,sprints.contents(project,next.id(),user).size());
        assertTrue(sprints.backlog(project,user).isEmpty());
        assertThrows(ResponseStatusException.class,()->sprints.start(project,next.id(),next.version(),user));
    }

    @Test void projectScopeAndInvalidDestinationRollback(){
        var user=actor();var stranger=actor();long project=project(user),other=project(user);
        issues.createIssue(project,"Private",null,IssueType.TASK,user);
        var first=sprint(project,user);var foreign=sprint(other,user);
        assertThrows(AccessDeniedException.class,()->sprints.list(project,stranger));
        assertThrows(AccessDeniedException.class,()->sprints.start(project,first.id(),0,stranger));
        assertThrows(ResponseStatusException.class,()->sprints.plan(other,foreign.id(),1,0,0,false,user));
        var planned=sprints.plan(project,first.id(),1,0,0,false,user);
        var active=sprints.start(project,first.id(),planned.version(),user);
        assertThrows(ResponseStatusException.class,()->sprints.complete(project,first.id(),active.version(),"SPRINT",foreign.id(),user));
        assertEquals("ACTIVE",sprints.list(project,user).get(0).state());
        assertEquals(1,sprints.contents(project,first.id(),user).size());
    }

    @Test void memberCanReadButCannotPlanAndDatesAreValidated(){
        var owner=actor();var member=actor();long project=project(owner);
        project(member);
        memberships.add(project,member.getClaimAsString("email"),com.flowtrack.projects.domain.ProjectRole.MEMBER,owner);
        var sprint=sprint(project,owner);
        assertEquals(1,sprints.list(project,member).size());
        assertThrows(AccessDeniedException.class,()->sprints.start(project,sprint.id(),0,member));
        assertThrows(AccessDeniedException.class,()->sprint(project,member));
        assertThrows(ResponseStatusException.class,()->sprints.create(project,"Wrong","",
            LocalDate.of(2026,11,26),LocalDate.of(2026,11,12),owner));
    }

    @Test void atMostOneSprintStartsWhenRequestsRace() throws Exception {
        var user=actor();long project=project(user);
        var first=sprint(project,user);var second=sprint(project,user);
        var ready=new CountDownLatch(2);var go=new CountDownLatch(1);
        try(var pool=Executors.newFixedThreadPool(2)){
            java.util.concurrent.Callable<Boolean> a=()->startAfterBarrier(project,first.id(),user,ready,go);
            java.util.concurrent.Callable<Boolean> b=()->startAfterBarrier(project,second.id(),user,ready,go);
            var fa=pool.submit(a);var fb=pool.submit(b);
            assertTrue(ready.await(10,TimeUnit.SECONDS));go.countDown();
            assertNotEquals(fa.get(20,TimeUnit.SECONDS),fb.get(20,TimeUnit.SECONDS));
        }
        assertEquals(1,sprints.list(project,user).stream().filter(s->s.state().equals("ACTIVE")).count());
    }
    boolean startAfterBarrier(long project,long id,Jwt actor,CountDownLatch ready,CountDownLatch go)throws Exception {
        ready.countDown();go.await();
        try{sprints.start(project,id,0,actor);return true;}catch(ResponseStatusException conflict){return false;}
    }
}
