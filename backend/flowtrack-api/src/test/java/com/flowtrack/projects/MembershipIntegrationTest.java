package com.flowtrack.projects;

import com.flowtrack.projects.application.MembershipService;
import com.flowtrack.projects.application.ProjectService;
import com.flowtrack.projects.persistence.ProjectRepository;
import com.flowtrack.projects.domain.ProjectRole;
import com.flowtrack.users.UserService;
import com.flowtrack.issues.application.IssueService;
import com.flowtrack.issues.api.dto.EditIssueRequest;
import com.flowtrack.issues.api.dto.MoveIssueRequest;
import com.flowtrack.issues.domain.IssueStatus;
import com.flowtrack.issues.domain.IssueType;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import java.util.UUID;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;
import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
@Testcontainers
class MembershipIntegrationTest {
    @Container static PostgreSQLContainer<?> postgres=new PostgreSQLContainer<>("postgres:16-alpine");
    @DynamicPropertySource static void config(DynamicPropertyRegistry r){
        r.add("spring.datasource.url",postgres::getJdbcUrl);r.add("spring.datasource.username",postgres::getUsername);
        r.add("spring.datasource.password",postgres::getPassword);
    }
    @Autowired MembershipService members;
    @Autowired ProjectService projects;
    @Autowired ProjectRepository projectRepo;
    @Autowired UserService users;
    @Autowired IssueService issues;
    @Autowired JdbcTemplate db;
    @Autowired TransactionTemplate tx;
    record Setup(long project,Jwt alice,Jwt bob,long aliceId,long bobId) {}
    Jwt user(){String id=UUID.randomUUID().toString();return Jwt.withTokenValue("test").header("alg","none")
            .subject(id).claim("email",id+"@test.local").claim("preferred_username",id).build();}
    Setup setup(){
        var alice=user();var bob=user();
        long id=projects.createProject("M"+UUID.randomUUID().toString().replace("-","").substring(0,8).toUpperCase(),"Membership",null,alice).getId();
        long bobId=users.getOrCreateUser(bob).getId(),aliceId=users.getOrCreateUser(alice).getId();
        members.add(id,bob.getClaimAsString("email"),ProjectRole.MEMBER,alice);
        issues.createIssue(id,"Assigned",null,IssueType.TASK,null,bobId,alice);
        return new Setup(id,alice,bob,aliceId,bobId);
    }

    @Test void demotingToViewerUnassignsAndRejectsWrites(){
        var f=setup();
        members.changeRole(f.project,f.bobId,ProjectRole.MEMBER,ProjectRole.VIEWER,f.alice);
        assertNull(issues.getIssueResponse(f.project,1L,f.alice).assigneeId());
        assertThrows(AccessDeniedException.class,()->issues.move(f.project,1L,new MoveIssueRequest(1L,IssueStatus.IN_PROGRESS),f.bob));
        assertThrows(ResponseStatusException.class,()->members.changeRole(f.project,f.bobId,ProjectRole.MEMBER,ProjectRole.MEMBER,f.alice));
        assertEquals(1,db.queryForObject("SELECT count(*) FROM outbox_events WHERE project_id=? AND envelope->>'eventType'='ROLE_CHANGED'",Integer.class,f.project));
    }

    @Test void removalIsProjectScopedAndCannotBePerformedByMember(){
        var f=setup();
        long other=projects.createProject("N"+UUID.randomUUID().toString().replace("-","").substring(0,8).toUpperCase(),"Other",null,f.alice).getId();
        members.add(other,f.bob.getClaimAsString("email"),ProjectRole.MEMBER,f.alice);
        assertThrows(AccessDeniedException.class,()->members.remove(f.project,f.aliceId,ProjectRole.PROJECT_ADMIN,f.bob));
        members.remove(f.project,f.bobId,ProjectRole.MEMBER,f.alice);
        assertThrows(AccessDeniedException.class,()->issues.board(f.project,f.bob));
        assertThrows(AccessDeniedException.class,()->members.list(f.project,f.bob));
        assertNull(issues.getIssueResponse(f.project,1L,f.alice).assigneeId());
        assertEquals(2,members.list(other,f.bob).size());
        assertThrows(AccessDeniedException.class,()->members.changeRole(f.project,f.bobId,ProjectRole.MEMBER,ProjectRole.PROJECT_ADMIN,f.bob));
    }

    @Test void lastAdministratorCannotLeaveOrDemoteThemselves(){
        var f=setup();
        assertThrows(ResponseStatusException.class,()->members.remove(f.project,f.aliceId,ProjectRole.PROJECT_ADMIN,f.alice));
        assertThrows(ResponseStatusException.class,()->members.changeRole(f.project,f.aliceId,ProjectRole.PROJECT_ADMIN,ProjectRole.MEMBER,f.alice));
        assertEquals(2,members.list(f.project,f.alice).size());
    }

    @Test void concurrentAdminRemovalsKeepAnAdministrator() throws Exception {
        var f=setup();members.changeRole(f.project,f.bobId,ProjectRole.MEMBER,ProjectRole.PROJECT_ADMIN,f.alice);
        var ready=new CountDownLatch(2);var go=new CountDownLatch(1);
        try(var pool=Executors.newFixedThreadPool(2)){
            var a=pool.submit(()->removeAfterBarrier(f.project,f.bobId,f.alice,ready,go));
            var b=pool.submit(()->removeAfterBarrier(f.project,f.aliceId,f.bob,ready,go));
            assertTrue(ready.await(5,TimeUnit.SECONDS));go.countDown();
            assertNotEquals(a.get(20,TimeUnit.SECONDS),b.get(20,TimeUnit.SECONDS));
        }
        assertEquals(1,db.queryForObject("SELECT count(*) FROM project_members WHERE project_id=? AND project_role='PROJECT_ADMIN'",Integer.class,f.project));
    }
    boolean removeAfterBarrier(long project,long user,Jwt actor,CountDownLatch ready,CountDownLatch go)throws Exception {
        ready.countDown();go.await();
        try{members.remove(project,user,ProjectRole.PROJECT_ADMIN,actor);return true;}
        catch(AccessDeniedException|ResponseStatusException denied){return false;}
    }

    @Test void queuedWriteRechecksMembershipAfterRemoval() throws Exception {
        var f=setup();
        var pending=new AtomicReference<Future<Boolean>>();
        try(var pool=Executors.newSingleThreadExecutor()){
            tx.executeWithoutResult(status->{
                projectRepo.findByIdForUpdate(f.project).orElseThrow();
                pending.set(pool.submit(()->{
                    try{
                        issues.edit(f.project,1L,new EditIssueRequest(0L,"Forbidden",null,null,null,null,null),f.bob);
                        return false;
                    }catch(AccessDeniedException denied){return true;}
                }));
                org.awaitility.Awaitility.await().atMost(java.time.Duration.ofSeconds(10)).until(()->
                    db.queryForObject("SELECT count(*) FROM pg_stat_activity WHERE datname=current_database() AND wait_event_type='Lock' AND lower(query) LIKE '%projects%'",Integer.class)>0);
                members.remove(f.project,f.bobId,ProjectRole.MEMBER,f.alice);
            });
            assertTrue(pending.get().get(20,TimeUnit.SECONDS));
        }
        assertEquals("Assigned",issues.getIssueResponse(f.project,1L,f.alice).title());
    }
}
