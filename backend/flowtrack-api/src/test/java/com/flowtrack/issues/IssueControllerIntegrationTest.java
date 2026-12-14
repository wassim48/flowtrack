
package com.flowtrack.issues;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.util.Arrays;
import java.util.Locale;
import java.util.UUID;

import static org.hamcrest.Matchers.*;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@Testcontainers
class IssueControllerIntegrationTest {

    @Container
    static PostgreSQLContainer postgres =
            new PostgreSQLContainer("postgres:16-alpine")
                    .withDatabaseName("flowtrack_test")
                    .withUsername("test")
                    .withPassword("test");

    @Container
    static org.testcontainers.containers.GenericContainer<?> redis =
            new org.testcontainers.containers.GenericContainer<>("redis:7-alpine").withExposedPorts(6379);

    @Autowired
    private org.springframework.jdbc.core.JdbcTemplate db;

    @Test
    void commentsAreProjectScopedAndRepeatedMentionsGenerateOneEvent() throws Exception {
        String owner = UUID.randomUUID().toString(), viewer = UUID.randomUUID().toString();
        long project = createProject(owner, "DISCUSS");
        createIssue(owner, project, "Discussion");
        String url = "/api/projects/" + project + "/issues/1/comments";
        mockMvc.perform(get("/api/me").with(user(viewer))).andExpect(status().isOk());
        mockMvc.perform(post("/api/projects/{id}/members",project).with(user(owner)).contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\""+viewer+"@test.local\",\"role\":\"VIEWER\"}")).andExpect(status().isCreated());
        String text = "{\"body\":\"Bonjour @test-user, merci @test-user\"}";
        mockMvc.perform(post(url).with(user(viewer)).contentType(MediaType.APPLICATION_JSON).content(text))
                .andExpect(status().isForbidden());
        mockMvc.perform(post(url).with(user(owner)).contentType(MediaType.APPLICATION_JSON).content(text))
                .andExpect(status().isCreated());
        mockMvc.perform(get(url).with(user(viewer))).andExpect(jsonPath("$",hasSize(1)));
        mockMvc.perform(get(url).with(user(UUID.randomUUID().toString()))).andExpect(status().isForbidden());
        var events = db.queryForList("""
                SELECT envelope->>'eventType' FROM outbox_events WHERE project_id=?
                AND topic='flowtrack.comment.events' ORDER BY seq
                """,String.class,project);
        org.junit.jupiter.api.Assertions.assertEquals(java.util.List.of("COMMENT_CREATED","COMMENT_MENTIONED"),events);
    }

    @Autowired
    private io.micrometer.core.instrument.MeterRegistry metrics;

    @DynamicPropertySource
    static void configureDatabase(DynamicPropertyRegistry registry) {
        registry.add("flowtrack.issue-creates-per-minute", () -> 6);
        registry.add("spring.data.redis.host", redis::getHost);
        registry.add("spring.data.redis.port", () -> redis.getMappedPort(6379));
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private StringRedisTemplate redisClient;

    @Test
    @EnabledIfSystemProperty(named = "flowtrack.board.benchmark", matches = "true")
    void measureBoardReadsAcrossRedisModes() throws Exception {
        String owner = UUID.randomUUID().toString();
        long project = createProject(owner, "BENCH");
        assertEquals(1000, db.update("""
                INSERT INTO issues (project_id, issue_number, title, description, status, reporter_id)
                SELECT p.id, n, 'Benchmark ticket ' || n, repeat('Synthetic description. ', 8),
                       (ARRAY['TODO', 'IN_PROGRESS', 'REVIEW', 'DONE'])[1 + n % 4], p.created_by
                FROM projects p CROSS JOIN generate_series(1, 1000) AS fixture(n)
                WHERE p.id = ?
                """, project));

        String url = "/api/projects/" + project + "/board";
        var request = get(url).with(user(owner));
        var initial = mockMvc.perform(request).andExpect(status().isOk())
                .andExpect(jsonPath("$.TODO", hasSize(250)))
                .andExpect(jsonPath("$.IN_PROGRESS", hasSize(250)))
                .andExpect(jsonPath("$.REVIEW", hasSize(250)))
                .andExpect(jsonPath("$.DONE", hasSize(250)))
                .andReturn().getResponse().getContentAsByteArray();
        var keys = redisClient.keys("flowtrack:board:*:" + project + ":*");
        assertEquals(1, keys.size(), "The initial read warmed the benchmark project");
        String key = keys.iterator().next();

        System.out.printf(Locale.ROOT, "Board benchmark: 1000 tickets, %d response bytes%n", initial.length);
        System.out.println("Redis mode | Samples | p50 (ms) | p95 (ms)");
        measureBoardMode(url, owner, initial, "hit", 15, () -> {});
        measureBoardMode(url, owner, initial, "miss", 15, () -> redisClient.delete(key));

        var docker = redis.getDockerClient();
        docker.pauseContainerCmd(redis.getContainerId()).exec();
        try {
            measureBoardMode(url, owner, initial, "unavailable", 3, () -> {});
        } finally {
            docker.unpauseContainerCmd(redis.getContainerId()).exec();
        }
    }

    private void measureBoardMode(String url, String owner, byte[] expected, String result, int warmup,
                                  Runnable prepare) throws Exception {
        var counter = metrics.counter("flowtrack.board.cache", "result", result);
        var samples = new long[60];
        double before = counter.count();
        for (int i = -warmup; i < samples.length; i++) {
            prepare.run();
            var request = get(url).with(user(owner));
            long start = System.nanoTime();
            var response = mockMvc.perform(request).andReturn().getResponse();
            long elapsed = System.nanoTime() - start;
            assertEquals(200, response.getStatus());
            assertArrayEquals(expected, response.getContentAsByteArray(), "The board payload must match");
            if (i >= 0) samples[i] = elapsed;
        }
        assertEquals(warmup + samples.length, counter.count() - before, "Every read must use the expected cache path");
        Arrays.sort(samples);
        System.out.printf(Locale.ROOT, "%s | %d | %.3f | %.3f%n", result, samples.length,
                samples[(int) Math.ceil(0.50 * samples.length) - 1] / 1_000_000.0,
                samples[(int) Math.ceil(0.95 * samples.length) - 1] / 1_000_000.0);
    }

    private SecurityMockMvcRequestPostProcessors.JwtRequestPostProcessor user(
            String subject
    ) {
        return jwt().jwt(token -> token
                .subject(subject)
                .claim("email", subject + "@test.local")
                .claim("preferred_username", "test-user"));
    }

    private Long createProject(
            String subject,
            String projectKey
    ) throws Exception {
        String body = """
                {
                  "projectKey": "%s",
                  "name": "Issues REST Test"
                }
                """.formatted(projectKey);

        String response = mockMvc.perform(post("/api/projects")
                        .with(user(subject))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated())
                .andReturn()
                .getResponse()
                .getContentAsString();

        return objectMapper.readTree(response).get("id").asLong();
    }

    private JsonNode createIssue(
            String subject,
            Long projectId,
            String title
    ) throws Exception {
        String body = objectMapper.writeValueAsString(
                java.util.Map.of(
                        "title", title,
                        "description", "Integration test issue",
                        "issueType", "TASK"
                )
        );

        String response = mockMvc.perform(
                        post("/api/projects/{projectId}/issues", projectId)
                                .with(user(subject))
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(body))
                .andExpect(status().isCreated())
                .andReturn()
                .getResponse()
                .getContentAsString();

        return objectMapper.readTree(response);
    }

    @Test
    void notificationOpensOnlyItsRecipientsVisibleTicket() throws Exception {
        String owner = UUID.randomUUID().toString();
        String viewer = UUID.randomUUID().toString();
        long project = createProject(owner, "NOTICE");
        createIssue(owner, project, "Linked ticket");
        mockMvc.perform(get("/api/me").with(user(viewer))).andExpect(status().isOk());
        String membership = "{\"email\":\"" + viewer + "@test.local\",\"role\":\"VIEWER\"}";
        mockMvc.perform(post("/api/projects/{id}/members", project).with(user(owner))
                        .contentType(MediaType.APPLICATION_JSON).content(membership))
                .andExpect(status().isCreated());
        long notification = db.queryForObject("""
                INSERT INTO notifications (event_id, recipient_id, project_id, actor_id, issue_key, kind, occurred_at)
                SELECT gen_random_uuid(), u.id, p.id, p.created_by, 'NOTICE-1', 'COMMENT_MENTIONED', now()
                FROM users u CROSS JOIN projects p WHERE u.keycloak_id = ? AND p.id = ?
                RETURNING id
                """, Long.class, UUID.fromString(viewer), project);
        String target = "/api/notifications/" + notification + "/ticket";
        mockMvc.perform(get(target).with(user(viewer))).andExpect(status().isOk())
                .andExpect(jsonPath("$.projectId").value(project))
                .andExpect(jsonPath("$.ticket.issueKey").value("NOTICE-1"))
                .andExpect(jsonPath("$.ticket.title").value("Linked ticket"));
        mockMvc.perform(get(target).with(user(owner))).andExpect(status().isNotFound());

        db.update("""
                DELETE FROM project_members WHERE project_id=?
                AND user_id=(SELECT id FROM users WHERE keycloak_id=?)
                """, project, UUID.fromString(viewer));
        mockMvc.perform(get(target).with(user(viewer))).andExpect(status().isNotFound());
        mockMvc.perform(post("/api/projects/{id}/members", project).with(user(owner))
                        .contentType(MediaType.APPLICATION_JSON).content(membership))
                .andExpect(status().isCreated());
        mockMvc.perform(delete("/api/projects/{id}/issues/1", project).param("expectedVersion", "0").with(user(owner)))
                .andExpect(status().isNoContent());
        mockMvc.perform(get(target).with(user(viewer))).andExpect(status().isNotFound());
    }

    @Test
    void boardShowsOnlyProjectIssuesGroupedByCurrentStatus() throws Exception {
        String owner = UUID.randomUUID().toString();
        Long project = createProject(owner, "BOARD");
        String url = "/api/projects/" + project + "/board";
        createIssue(owner, createProject(owner, "OTHERBOARD"), "Other project");
        createIssue(owner, project, "Older");
        createIssue(owner, project, "Newer");
        var moving = createIssue(owner, project, "Moving");

        mockMvc.perform(patch("/api/projects/{id}/issues/3/status", project).with(user(owner))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"newStatus":"IN_PROGRESS","expectedVersion":%d}
                                """.formatted(moving.get("version").asLong())))
                .andExpect(status().isOk());

        mockMvc.perform(get(url)).andExpect(status().isUnauthorized());
        mockMvc.perform(get(url).with(user(UUID.randomUUID().toString())))
                .andExpect(status().isForbidden());
        mockMvc.perform(get(url).with(user(owner)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.TODO[*].title", contains("Newer", "Older")))
                .andExpect(jsonPath("$.IN_PROGRESS[*].title", contains("Moving")))
                .andExpect(jsonPath("$.IN_PROGRESS[0].version").value(1))
                .andExpect(jsonPath("$.REVIEW", hasSize(0)))
                .andExpect(jsonPath("$.DONE", hasSize(0)));
    }

    @Test
    void shouldRejectUnauthenticatedIssueCreation() throws Exception {
        mockMvc.perform(post("/api/projects/1/issues")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "title": "Test",
                                  "issueType": "TASK"
                                }
                                """))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void shouldCreateIssueAndReturnGeneratedKey() throws Exception {
        String subject = UUID.randomUUID().toString();
        Long projectId = createProject(subject, "ISSUEA");

        mockMvc.perform(post("/api/projects/{projectId}/issues", projectId)
                        .with(user(subject))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "title": "Implement login",
                                  "description": "Use Keycloak",
                                  "issueType": "STORY"
                                }
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.issueNumber").value(1))
                .andExpect(jsonPath("$.issueKey").value("ISSUEA-1"))
                .andExpect(jsonPath("$.title").value("Implement login"))
                .andExpect(jsonPath("$.issueType").value("STORY"))
                .andExpect(jsonPath("$.status").value("TODO"))
                .andExpect(jsonPath("$.priority").value("MEDIUM"))
                .andExpect(jsonPath("$.reporterId").isNumber())
                .andExpect(header().string(
                        "Location",
                        "/api/projects/" + projectId + "/issues/1"
                ));
    }

    @Test
    void shouldPersistPriorityAndDescriptionOnCreation() throws Exception {
        String owner = UUID.randomUUID().toString();
        Long project = createProject(owner, "RICH");
        mockMvc.perform(post("/api/projects/{id}/issues", project).with(user(owner))
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"title":"Fix login","description":"Session expires","priority":"CRITICAL","issueType":"BUG"}
                        """)).andExpect(status().isCreated());
        mockMvc.perform(get("/api/projects/{id}/issues/1", project).with(user(owner)))
                .andExpect(jsonPath("$.description").value("Session expires"))
                .andExpect(jsonPath("$.priority").value("CRITICAL"))
                .andExpect(jsonPath("$.issueType").value("BUG"));
    }

    @Test
    void assignmentRequiresAnEligibleProjectMember() throws Exception {
        String owner = UUID.randomUUID().toString(), bob = UUID.randomUUID().toString();
        long project = createProject(owner, "TEAM");
        String members = "/api/projects/" + project + "/members";
        String ticket = "/api/projects/" + project + "/issues/1";
        createIssue(owner, project, "Shared task");
        String profile = mockMvc.perform(get("/api/me").with(user(bob))).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        long id = objectMapper.readTree(profile).get("id").asLong();
        String assign = """
                {"assignment":{"userId":%d},"expectedVersion":0}
                """.formatted(id);
        mockMvc.perform(patch(ticket).with(user(owner)).contentType(MediaType.APPLICATION_JSON).content(assign))
                .andExpect(status().isBadRequest());
        String add = """
                {"email":"%s@test.local","role":"MEMBER"}
                """.formatted(bob);
        mockMvc.perform(post(members).with(user(owner)).contentType(MediaType.APPLICATION_JSON).content(add))
                .andExpect(status().isCreated());
        mockMvc.perform(post(members).with(user(bob)).contentType(MediaType.APPLICATION_JSON).content(add))
                .andExpect(status().isForbidden());
        mockMvc.perform(patch(ticket).with(user(owner)).contentType(MediaType.APPLICATION_JSON).content(assign))
                .andExpect(status().isOk());
        mockMvc.perform(get(ticket).with(user(bob))).andExpect(status().isOk())
                .andExpect(jsonPath("$.assigneeId").value((int) id));
    }

    @Test
    void deletingRequiresAdministratorAndCurrentVersion() throws Exception {
        String owner = UUID.randomUUID().toString();
        long project = createProject(owner, "DELETE");
        createIssue(owner, project, "To remove");
        String url = "/api/projects/" + project + "/issues/1";
        mockMvc.perform(delete(url).param("expectedVersion","0").with(user(UUID.randomUUID().toString())))
                .andExpect(status().isForbidden());
        mockMvc.perform(delete(url).param("expectedVersion","1").with(user(owner)))
                .andExpect(status().isConflict());
        mockMvc.perform(get(url).with(user(owner))).andExpect(status().isOk());
        mockMvc.perform(delete(url).param("expectedVersion","0").with(user(owner)))
                .andExpect(status().isNoContent());
        mockMvc.perform(get(url).with(user(owner))).andExpect(status().isNotFound());
    }

    @Test
    void cachedBoardChecksAccessAndReflectsCommittedChanges() throws Exception {
        String alice = UUID.randomUUID().toString();
        long project = createProject(alice, "CACHE");
        String board = "/api/projects/" + project + "/board";
        String issue = "/api/projects/" + project + "/issues/1";
        createIssue(alice, project, "Original");
        mockMvc.perform(get(board + "/counters").with(user(alice))).andExpect(jsonPath("$.TODO").value(1));
        var hits = metrics.counter("flowtrack.board.cache", "result", "hit");
        double before = hits.count();
        mockMvc.perform(get(board).with(user(alice))).andExpect(jsonPath("$.TODO[0].title").value("Original"));
        mockMvc.perform(get(board).with(user(alice))).andExpect(jsonPath("$.TODO[0].title").value("Original"));
        org.junit.jupiter.api.Assertions.assertEquals(before + 1, hits.count());
        mockMvc.perform(get(board).with(user(UUID.randomUUID().toString()))).andExpect(status().isForbidden());
        mockMvc.perform(patch(issue).with(user(alice)).contentType(MediaType.APPLICATION_JSON)
                .content("{\"expectedVersion\":0,\"title\":\"Changed\"}")).andExpect(status().isOk());
        mockMvc.perform(get(board).with(user(alice))).andExpect(jsonPath("$.TODO[0].title").value("Changed"));
        mockMvc.perform(delete(issue).with(user(alice)).param("expectedVersion","1")).andExpect(status().isNoContent());
        mockMvc.perform(get(board).with(user(alice))).andExpect(jsonPath("$.TODO", hasSize(0)));
        mockMvc.perform(get(board + "/counters").with(user(alice))).andExpect(jsonPath("$.TODO").value(0));
    }

    @Test
    void excessIssueCreationReturns429WithoutAddingATicket() throws Exception {
        String owner = UUID.randomUUID().toString();
        Long project = createProject(owner, "LIMIT");
        for (int i = 0; i < 6; i++) createIssue(owner, project, "Accepted " + i);
        mockMvc.perform(post("/api/projects/{id}/issues", project).with(user(owner))
                .contentType(MediaType.APPLICATION_JSON).content("{\"title\":\"Limited\",\"issueType\":\"TASK\"}"))
                .andExpect(status().isTooManyRequests());
        mockMvc.perform(get("/api/projects/{id}/board/counters", project).with(user(owner)))
                .andExpect(jsonPath("$.TODO").value(6));
    }

    @Test
    void planningFieldsPersistCanBeClearedAndRejectStaleEdits() throws Exception {
        String owner = UUID.randomUUID().toString();
        long project = createProject(owner,"ESTIMATE");
        String url="/api/projects/"+project+"/issues";
        mockMvc.perform(post(url).with(user(owner)).contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"title":"Estimate","issueType":"TASK","dueDate":"2026-11-26","storyPoints":8}
                        """)).andExpect(status().isCreated()).andExpect(jsonPath("$.storyPoints").value(8));
        mockMvc.perform(patch(url+"/1").with(user(owner)).contentType(MediaType.APPLICATION_JSON)
                .content("{\"expectedVersion\":0,\"title\":\"Renamed\"}")).andExpect(status().isOk());
        mockMvc.perform(get(url+"/1").with(user(owner))).andExpect(jsonPath("$.dueDate").value("2026-11-26"))
                .andExpect(jsonPath("$.storyPoints").value(8));
        mockMvc.perform(patch(url+"/1").with(user(owner)).contentType(MediaType.APPLICATION_JSON)
                .content("{\"expectedVersion\":0,\"planning\":{\"dueDate\":null,\"storyPoints\":null}}"))
                .andExpect(status().isConflict());
        mockMvc.perform(patch(url+"/1").with(user(owner)).contentType(MediaType.APPLICATION_JSON)
                .content("{\"expectedVersion\":1,\"planning\":{\"dueDate\":null,\"storyPoints\":null}}"))
                .andExpect(status().isOk());
        mockMvc.perform(get(url+"/1").with(user(owner))).andExpect(jsonPath("$.dueDate").isEmpty())
                .andExpect(jsonPath("$.storyPoints").isEmpty());
        mockMvc.perform(get("/api/projects/"+project+"/board").with(user(owner)))
                .andExpect(jsonPath("$.TODO[0].storyPoints").isEmpty());
    }

    @Test
    void invalidEstimatesNeverCreateOrModifyTickets() throws Exception {
        String owner = UUID.randomUUID().toString();
        long project = createProject(owner,"BADPOINTS");
        String url="/api/projects/"+project+"/issues";
        for(String value:java.util.List.of("-1","1001","2.5")) {
            mockMvc.perform(post(url).with(user(owner)).contentType(MediaType.APPLICATION_JSON)
                    .content("{\"title\":\"Invalid\",\"issueType\":\"TASK\",\"storyPoints\":"+value+"}"))
                    .andExpect(status().isBadRequest());
        }
        createIssue(owner,project,"Keep");
        mockMvc.perform(patch(url+"/1").with(user(owner)).contentType(MediaType.APPLICATION_JSON)
                .content("{\"expectedVersion\":0,\"planning\":{\"storyPoints\":-1}}"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get(url+"/1").with(user(owner))).andExpect(jsonPath("$.version").value(0));
    }

    @Test
    void labelsAreNormalizedVersionedAndScopedToProject() throws Exception {
        String owner=UUID.randomUUID().toString();
        long first=createProject(owner,"LABELONE"),second=createProject(owner,"LABELTWO");
        String url="/api/projects/"+first+"/issues";
        String body="{\"title\":\"Labels\",\"issueType\":\"TASK\",\"labels\":[\"Backend\",\" backend \",\"sécurité\"]}";
        mockMvc.perform(post(url).with(user(owner)).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.labels",contains("backend","sécurité")));
        mockMvc.perform(post("/api/projects/"+second+"/issues").with(user(owner)).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated());
        org.junit.jupiter.api.Assertions.assertEquals(2,db.queryForObject("SELECT count(*) FROM labels WHERE name='backend' AND project_id IN (?,?)",Integer.class,first,second));
        mockMvc.perform(get("/api/projects/"+first+"/board").with(user(owner))).andExpect(jsonPath("$.TODO[0].labels",contains("backend","sécurité")));
        mockMvc.perform(patch(url+"/1").with(user(owner)).contentType(MediaType.APPLICATION_JSON)
                .content("{\"expectedVersion\":0,\"labels\":[\"frontend\"]}")).andExpect(status().isOk()).andExpect(jsonPath("$.version").value(1));
        mockMvc.perform(patch(url+"/1").with(user(owner)).contentType(MediaType.APPLICATION_JSON)
                .content("{\"expectedVersion\":0,\"labels\":[]}")).andExpect(status().isConflict());
        mockMvc.perform(patch(url+"/1").with(user(owner)).contentType(MediaType.APPLICATION_JSON)
                .content("{\"expectedVersion\":1,\"title\":\"Keep\"}")).andExpect(status().isOk()).andExpect(jsonPath("$.labels",contains("frontend")));
        mockMvc.perform(patch(url+"/1").with(user(owner)).contentType(MediaType.APPLICATION_JSON)
                .content("{\"expectedVersion\":2,\"labels\":[]}")).andExpect(status().isOk());
        mockMvc.perform(get("/api/projects/"+first+"/board").with(user(owner))).andExpect(jsonPath("$.TODO[0].labels",hasSize(0)));
        long label=db.queryForObject("SELECT id FROM labels WHERE project_id=? AND name='backend'",Long.class,second);
        long issue=db.queryForObject("SELECT id FROM issues WHERE project_id=? AND issue_number=1",Long.class,first);
        org.junit.jupiter.api.Assertions.assertThrows(org.springframework.dao.DataIntegrityViolationException.class,
                ()->db.update("INSERT INTO issue_labels(issue_id,label_id) VALUES(?,?)",issue,label));
    }

    @Test
    void invalidLabelsDoNotModifyTicket() throws Exception {
        String owner=UUID.randomUUID().toString();long project=createProject(owner,"BADLABEL");
        createIssue(owner,project,"Keep");
        String url="/api/projects/"+project+"/issues/1";
        for(Object labels:java.util.List.of(java.util.List.of(" "),java.util.List.of("x".repeat(41)),java.util.Collections.nCopies(11,"backend"))) {
            mockMvc.perform(patch(url).with(user(owner)).contentType(MediaType.APPLICATION_JSON)
                    .content(objectMapper.writeValueAsString(java.util.Map.of("expectedVersion",0,"labels",labels))))
                    .andExpect(status().isBadRequest());
        }
        mockMvc.perform(get(url).with(user(owner))).andExpect(jsonPath("$.version").value(0));
    }

    @Test
    void viewerCannotMoveTicketEvenWithDirectApiCall() throws Exception {
        String owner=UUID.randomUUID().toString(),viewer=UUID.randomUUID().toString();
        long project=createProject(owner,"READONLY");
        createIssue(owner,project,"Protected");
        mockMvc.perform(get("/api/me").with(user(viewer))).andExpect(status().isOk());
        mockMvc.perform(post("/api/projects/"+project+"/members").with(user(owner)).contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(java.util.Map.of("email",viewer+"@test.local","role","VIEWER"))))
                .andExpect(status().isCreated());
        mockMvc.perform(patch("/api/projects/"+project+"/issues/1/status").with(user(viewer)).contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(java.util.Map.of("expectedVersion",0,"newStatus","IN_PROGRESS"))))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/projects/"+project+"/issues/1").with(user(viewer)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("TODO"));
    }
    @Test
    void shouldRejectInvalidIssueRequest() throws Exception {
        String subject = UUID.randomUUID().toString();
        Long projectId = createProject(subject, "ISSUEB");

        mockMvc.perform(post("/api/projects/{projectId}/issues", projectId)
                        .with(user(subject))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "title": "",
                                  "issueType": null
                                }
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
    }

    @Test
    void shouldRejectUnknownIssueType() throws Exception {
        String subject = UUID.randomUUID().toString();
        Long projectId = createProject(subject, "ISSUEC");

        mockMvc.perform(post("/api/projects/{projectId}/issues", projectId)
                        .with(user(subject))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "title": "Invalid type",
                                  "issueType": "FEATURE"
                                }
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MALFORMED_REQUEST"));
    }

    @Test
    void shouldListIssuesWithPagination() throws Exception {
        String subject = UUID.randomUUID().toString();
        Long projectId = createProject(subject, "ISSUED");

        createIssue(subject, projectId, "First issue");
        createIssue(subject, projectId, "Second issue");
        createIssue(subject, projectId, "Third issue");

        mockMvc.perform(get("/api/projects/{projectId}/issues", projectId)
                        .with(user(subject))
                        .param("page", "0")
                        .param("size", "2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content", hasSize(2)))
                .andExpect(jsonPath("$.content[0].issueNumber").value(3))
                .andExpect(jsonPath("$.content[1].issueNumber").value(2))
                .andExpect(jsonPath("$.totalElements").value(3));
    }

    @Test
    void shouldGetIssueByProjectAndNumber() throws Exception {
        String subject = UUID.randomUUID().toString();
        Long projectId = createProject(subject, "ISSUEE");

        createIssue(subject, projectId, "Find me");

        mockMvc.perform(get(
                        "/api/projects/{projectId}/issues/{issueNumber}",
                        projectId,
                        1
                ).with(user(subject)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.issueKey").value("ISSUEE-1"))
                .andExpect(jsonPath("$.title").value("Find me"));
    }

    @Test
    void shouldReturn404ForMissingIssue() throws Exception {
        String subject = UUID.randomUUID().toString();
        Long projectId = createProject(subject, "ISSUEF");

        mockMvc.perform(get(
                        "/api/projects/{projectId}/issues/{issueNumber}",
                        projectId,
                        999
                ).with(user(subject)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"));
    }

    @Test
    void shouldRejectNonMemberAccess() throws Exception {
        String owner = UUID.randomUUID().toString();
        String outsider = UUID.randomUUID().toString();

        Long projectId = createProject(owner, "ISSUEG");
        createIssue(owner, projectId, "Private issue");

        mockMvc.perform(get("/api/projects/{projectId}/issues", projectId)
                        .with(user(outsider)))
                .andExpect(status().isForbidden());

        mockMvc.perform(get(
                        "/api/projects/{projectId}/issues/{issueNumber}",
                        projectId,
                        1
                ).with(user(outsider)))
                .andExpect(status().isForbidden());

        mockMvc.perform(post("/api/projects/{projectId}/issues", projectId)
                        .with(user(outsider))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "title": "Unauthorized creation",
                                  "issueType": "TASK"
                                }
                                """))
                .andExpect(status().isForbidden());
    }

    @Test
    void editsAndMovesRequireCurrentVersionAndProjectWriteAccess() throws Exception {
        String owner = UUID.randomUUID().toString();
        Long project = createProject(owner, "EDIT");
        long version = createIssue(owner, project, "Original").get("version").asLong();
        String url = "/api/projects/" + project + "/issues/1";
        String edit = """
                {"expectedVersion":%d,"title":"Updated"}
                """.formatted(version);
        mockMvc.perform(patch(url).with(user(UUID.randomUUID().toString()))
                        .contentType(MediaType.APPLICATION_JSON).content(edit))
                .andExpect(status().isForbidden());
        mockMvc.perform(patch(url).with(user(owner)).contentType(MediaType.APPLICATION_JSON).content(edit))
                .andExpect(status().isOk()).andExpect(jsonPath("$.title").value("Updated"))
                .andExpect(jsonPath("$.version").value((int) version + 1));
        for (String next : java.util.List.of("DONE", "IN_PROGRESS", "REVIEW", "DONE")) {
            String move = """
                    {"expectedVersion":%d,"newStatus":"%s"}
                    """.formatted(version + 1, next);
            var result = mockMvc.perform(patch(url + "/status").with(user(owner))
                    .contentType(MediaType.APPLICATION_JSON).content(move));
            if (version == 0 && next.equals("DONE")) {
                result.andExpect(status().isBadRequest());
            } else {
                version++;
                result.andExpect(status().isOk()).andExpect(jsonPath("$.status").value(next));
            }
        }
        mockMvc.perform(patch(url).with(user(owner)).contentType(MediaType.APPLICATION_JSON)
                        .content(edit.replace("Updated", "Stale")))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("ISSUE_VERSION_CONFLICT"));
        mockMvc.perform(get(url).with(user(owner))).andExpect(jsonPath("$.title").value("Updated"))
                .andExpect(jsonPath("$.status").value("DONE"));
    }

    @Test
    void shouldRejectInvalidPagination() throws Exception {
        String subject = UUID.randomUUID().toString();
        Long projectId = createProject(subject, "ISSUEH");

        mockMvc.perform(get("/api/projects/{projectId}/issues", projectId)
                        .with(user(subject))
                        .param("page", "-1"))
                .andExpect(status().isBadRequest());

        mockMvc.perform(get("/api/projects/{projectId}/issues", projectId)
                        .with(user(subject))
                        .param("size", "101"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void shouldNotExposeIssueFromAnotherProject() throws Exception {
        String subject = UUID.randomUUID().toString();

        Long firstProject = createProject(subject, "ISSUEI");
        Long secondProject = createProject(subject, "ISSUEJ");

        createIssue(subject, firstProject, "Private to first project");

        mockMvc.perform(get(
                        "/api/projects/{projectId}/issues/{issueNumber}",
                        secondProject,
                        1
                ).with(user(subject)))
                .andExpect(status().isNotFound());
    }
}
