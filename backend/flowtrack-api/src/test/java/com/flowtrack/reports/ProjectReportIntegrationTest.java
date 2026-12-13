package com.flowtrack.reports;

import com.flowtrack.issues.api.dto.MoveIssueRequest;
import com.flowtrack.issues.application.IssueService;
import com.flowtrack.issues.domain.Issue;
import com.flowtrack.issues.domain.IssueStatus;
import com.flowtrack.issues.domain.IssueType;
import com.flowtrack.projects.application.MembershipService;
import com.flowtrack.projects.application.ProjectService;
import com.flowtrack.projects.domain.ProjectRole;
import com.flowtrack.sprints.SprintService;
import com.flowtrack.users.UserService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

import static org.hamcrest.Matchers.nullValue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@Testcontainers
class ProjectReportIntegrationTest {
    @Container
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:16-alpine");

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
    }

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate db;
    @Autowired IssueService issues;
    @Autowired SprintService sprints;
    @Autowired MembershipService memberships;
    @Autowired ProjectService projects;
    @Autowired UserService users;

    @Test
    void combinesCurrentTicketsMeasuredCyclesAndClosedSprintSnapshots() throws Exception {
        var owner = actor("owner");
        long project = projects.createProject("REPORT", "Delivery", null, owner).getId();
        long other = projects.createProject("OTHER", "Other project", null, owner).getId();
        var done = issues.createIssue(project, "Shipped", null, IssueType.TASK, owner);
        var carried = issues.createIssue(project, "Carried over", null, IssueType.TASK, owner);
        var legacy = issues.createIssue(project, "Legacy ticket", null, IssueType.TASK, owner);
        issues.createIssue(project, "Open", null, IssueType.TASK, owner);

        var sprint = sprint(project, "December release", owner);
        sprint = sprints.plan(project, sprint.id(), done.getIssueNumber(), sprint.version(), done.getVersion(), false, owner);
        sprint = sprints.plan(project, sprint.id(), carried.getIssueNumber(), sprint.version(), carried.getVersion(), false, owner);
        finish(done, owner);
        close(project, sprint, owner);

        finish(carried, owner);
        finish(legacy, owner);
        var start = OffsetDateTime.parse("2026-12-01T09:00:00Z");
        transition(done, IssueStatus.IN_PROGRESS, start);
        transition(done, IssueStatus.DONE, start.plusHours(1));
        transition(carried, IssueStatus.IN_PROGRESS, start);
        transition(carried, IssueStatus.DONE, start.plusHours(2));
        transition(legacy, IssueStatus.DONE, start);

        close(project, sprint(project, "Empty sprint", owner), owner);
        sprint(project, "Planned sprint", owner);
        var foreign = issues.createIssue(other, "Unrelated", null, IssueType.TASK, owner);
        finish(foreign, owner);
        transition(foreign, IssueStatus.IN_PROGRESS, start);
        transition(foreign, IssueStatus.DONE, start.plusHours(8));
        close(other, sprint(other, "Other project sprint", owner), owner);

        mvc.perform(get(path(project)).with(jwt().jwt(owner)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.issues.total").value(4))
                .andExpect(jsonPath("$.issues.completed").value(3))
                .andExpect(jsonPath("$.issues.measured").value(2))
                .andExpect(jsonPath("$.issues.averageCycleSeconds").value(5400))
                .andExpect(jsonPath("$.recentSprints.length()").value(2))
                .andExpect(jsonPath("$.recentSprints[0].name").value("Empty sprint"))
                .andExpect(jsonPath("$.recentSprints[0].total").value(0))
                .andExpect(jsonPath("$.recentSprints[0].completed").value(0))
                .andExpect(jsonPath("$.recentSprints[1].name").value("December release"))
                .andExpect(jsonPath("$.recentSprints[1].total").value(2))
                .andExpect(jsonPath("$.recentSprints[1].completed").value(1));
    }

    @Test
    void reportsRequireMembershipAndHandleAnEmptyProject() throws Exception {
        var owner = actor("admin");
        var viewer = actor("viewer");
        long project = projects.createProject("EMPTY", "Empty", null, owner).getId();
        users.getOrCreateUser(viewer);

        mvc.perform(get(path(project))).andExpect(status().isUnauthorized());
        mvc.perform(get(path(project)).with(jwt().jwt(viewer))).andExpect(status().isForbidden());

        var membership = memberships.add(project, viewer.getClaimAsString("email"), ProjectRole.VIEWER, owner);
        mvc.perform(get(path(project)).with(jwt().jwt(viewer)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.issues.total").value(0))
                .andExpect(jsonPath("$.issues.completed").value(0))
                .andExpect(jsonPath("$.issues.measured").value(0))
                .andExpect(jsonPath("$.issues.averageCycleSeconds").value(nullValue()))
                .andExpect(jsonPath("$.recentSprints").isEmpty());

        memberships.remove(project, membership.id(), ProjectRole.VIEWER, owner);
        mvc.perform(get(path(project)).with(jwt().jwt(viewer))).andExpect(status().isForbidden());
    }

    private static String path(long project) {
        return "/api/projects/" + project + "/reports";
    }

    private static Jwt actor(String name) {
        return Jwt.withTokenValue("test").header("alg", "none").subject(UUID.randomUUID().toString())
                .claim("email", name + "@example.test").claim("preferred_username", name).build();
    }

    private SprintService.Sprint sprint(long project, String name, Jwt owner) {
        var start = LocalDate.of(2026, 12, 1);
        return sprints.create(project, name, "", start, start.plusDays(14), owner);
    }

    private void close(long project, SprintService.Sprint sprint, Jwt owner) {
        var active = sprints.start(project, sprint.id(), sprint.version(), owner);
        sprints.complete(project, active.id(), active.version(), "BACKLOG", null, owner);
    }

    private void finish(Issue issue, Jwt owner) {
        long version = issue.getVersion();
        for (var next : List.of(IssueStatus.IN_PROGRESS, IssueStatus.REVIEW, IssueStatus.DONE)) {
            version = issues.move(issue.getProject().getId(), issue.getIssueNumber(),
                    new MoveIssueRequest(version, next), owner).version();
        }
    }

    private void transition(Issue issue, IssueStatus status, OffsetDateTime at) {
        db.update("""
                INSERT INTO issue_activity(event_id, project_id, issue_id, actor_id, kind, occurred_at, data)
                VALUES (?, ?, ?, ?, 'ISSUE_STATUS_CHANGED', ?, jsonb_build_object('newStatus', ?::text))
                """, UUID.randomUUID(), issue.getProject().getId(), issue.getId(),
                issue.getReporter().getId(), at, status.name());
    }
}
