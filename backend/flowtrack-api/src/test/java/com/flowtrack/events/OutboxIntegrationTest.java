package com.flowtrack.events;

import io.micrometer.core.instrument.MeterRegistry;
import tools.jackson.databind.ObjectMapper;
import com.flowtrack.issues.api.dto.MoveIssueRequest;
import com.flowtrack.issues.application.IssueService;
import com.flowtrack.issues.domain.IssueStatus;
import com.flowtrack.projects.application.MembershipService;
import com.flowtrack.projects.domain.ProjectRole;
import com.flowtrack.users.UserService;
import com.flowtrack.issues.domain.IssueType;
import com.flowtrack.projects.application.ProjectService;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.KafkaHeaders;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.concurrent.TimeUnit;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.httpBasic;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "flowtrack.monitoring.password=test-scrape-password",
        "management.prometheus.metrics.export.enabled=true"
})
@ActiveProfiles("monitoring")
@AutoConfigureMockMvc
@Testcontainers
class OutboxIntegrationTest {
    @Container static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:16-alpine");
    @Container static KafkaContainer broker = new KafkaContainer("apache/kafka:4.3.2");

    @DynamicPropertySource
    static void config(DynamicPropertyRegistry r) {
        r.add("spring.datasource.url", postgres::getJdbcUrl);
        r.add("spring.datasource.username", postgres::getUsername);
        r.add("spring.datasource.password", postgres::getPassword);
        r.add("flowtrack.activity.enabled", () -> true);
        r.add("flowtrack.notifications.enabled", () -> true);
        r.add("spring.kafka.bootstrap-servers", broker::getBootstrapServers);
    }

    @Autowired ProjectService projects;
    @Autowired IssueService issues;
    @Autowired MembershipService members;
    @Autowired UserService users;
    @Autowired JdbcTemplate db;
    @Autowired TransactionTemplate tx;
    @Autowired OutboxPublisher publisher;
    @Autowired KafkaTemplate<String, String> kafka;
    @Autowired MeterRegistry metrics;
    @Autowired ObjectMapper json;
    @Autowired MockMvc mvc;

    @Test
    void onlyTheScraperCanReadMetrics() throws Exception {
        mvc.perform(get("/actuator/prometheus")).andExpect(status().isUnauthorized());
        mvc.perform(get("/actuator/prometheus").with(jwt())).andExpect(status().isForbidden());
        mvc.perform(get("/actuator/prometheus").with(httpBasic("prometheus", "wrong")))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/api/me").with(httpBasic("prometheus", "test-scrape-password")))
                .andExpect(status().isUnauthorized());
        expectMetric("flowtrack_sse_connections 0.0");
    }

    @Test
    @org.springframework.transaction.annotation.Transactional
    void projectsMilestonesOncePerRecipientWithoutNotifyingTheActor() throws Exception {
        var alice = testUser("status-alice");
        var bob = testUser("status-bob");
        var carol = testUser("status-carol");
        long projectId = projects.createProject("MILE", "Milestones", null, alice).getId();
        long bobId = users.getOrCreateUser(bob).getId();
        users.getOrCreateUser(carol);
        members.add(projectId, bob.getClaimAsString("email"), ProjectRole.MEMBER, alice);
        members.add(projectId, carol.getClaimAsString("email"), ProjectRole.MEMBER, alice);

        var ticket = issues.createIssue(projectId, "Prepare release", null, IssueType.TASK, null, bobId, alice);
        var ongoing = issues.move(projectId, ticket.getIssueNumber(),
                new MoveIssueRequest(ticket.getVersion(), IssueStatus.IN_PROGRESS), carol);
        consumer.receive(latestStatusEvent(projectId));
        assertTrue(inbox.page(UUID.fromString(alice.getSubject()), Long.MAX_VALUE).items().isEmpty());

        var review = issues.move(projectId, ticket.getIssueNumber(),
                new MoveIssueRequest(ongoing.version(), IssueStatus.REVIEW), carol);
        String reviewEvent = latestStatusEvent(projectId);
        consumer.receive(reviewEvent);
        consumer.receive(reviewEvent);
        // Completing the ticket as its assignee notifies the reporter only.
        issues.move(projectId, ticket.getIssueNumber(), new MoveIssueRequest(review.version(), IssueStatus.DONE), bob);
        consumer.receive(latestStatusEvent(projectId));

        assertEquals(List.of("ISSUE_COMPLETED", "ISSUE_IN_REVIEW"),
                inbox.page(UUID.fromString(alice.getSubject()), Long.MAX_VALUE).items().stream()
                        .map(com.flowtrack.notifications.NotificationInbox.Item::kind).toList());
        assertEquals(List.of("ISSUE_IN_REVIEW"),
                inbox.page(UUID.fromString(bob.getSubject()), Long.MAX_VALUE).items().stream()
                        .map(com.flowtrack.notifications.NotificationInbox.Item::kind).toList());
        assertTrue(inbox.page(UUID.fromString(carol.getSubject()), Long.MAX_VALUE).items().isEmpty());
    }

    @Test
    void quarantinesAnInvalidCommentEventAndProcessesTheNextRecord() throws Exception {
        var recipient = testUser("dlt-recipient");
        var project = projects.createProject("DLT", "Kafka recovery", null, recipient);
        long authorId = users.getOrCreateUser(testUser("dlt-author")).getId();

        // Inject a Kafka record directly to exercise the consumer error path.
        String topic = "flowtrack.comment.events";
        String key = project.getId().toString();
        var invalid = kafka.send(topic, 0, key, "{").get(10, TimeUnit.SECONDS).getRecordMetadata();

        var nextId = UUID.randomUUID();
        var next = json.createObjectNode()
                .put("eventId", nextId.toString())
                .put("eventType", "COMMENT_MENTIONED")
                .put("schemaVersion", 1)
                .put("aggregateType", "COMMENT")
                .put("aggregateId", "1")
                .put("projectId", key)
                .put("actorId", Long.toString(authorId))
                .put("occurredAt", OffsetDateTime.now().toString());
        next.putObject("data")
                .put("issueId", 1)
                .put("commentId", 1)
                .put("issueKey", "DLT-1")
                .put("recipientId", project.getCreatedBy().getId());
        var valid = kafka.send(topic, invalid.partition(), key, next.toString())
                .get(10, TimeUnit.SECONDS).getRecordMetadata();
        assertEquals(invalid.offset() + 1, valid.offset());

        var groups = new HashSet<String>();
        try (var reader = new KafkaConsumer<String, String>(consumerSettings())) {
            reader.subscribe(List.of(topic + ".dlt"));
            long deadline = System.nanoTime() + Duration.ofSeconds(35).toNanos();
            while (groups.size() < 2 && System.nanoTime() < deadline) {
                for (var record : reader.poll(Duration.ofMillis(300))) {
                    assertEquals("{", record.value());
                    assertEquals(key, record.key());
                    var headers = record.headers();
                    assertEquals(topic, new String(headers.lastHeader(KafkaHeaders.DLT_ORIGINAL_TOPIC).value(),
                            StandardCharsets.UTF_8));
                    assertEquals(invalid.partition(), ByteBuffer.wrap(
                            headers.lastHeader(KafkaHeaders.DLT_ORIGINAL_PARTITION).value()).getInt());
                    assertEquals(invalid.offset(), ByteBuffer.wrap(
                            headers.lastHeader(KafkaHeaders.DLT_ORIGINAL_OFFSET).value()).getLong());
                    groups.add(new String(headers.lastHeader(KafkaHeaders.DLT_ORIGINAL_CONSUMER_GROUP).value(),
                            StandardCharsets.UTF_8));
                }
            }
        }
        assertEquals(Set.of("flowtrack-activity-v1", "flowtrack-notifications-v1"), groups);

        long deadline = System.nanoTime() + Duration.ofSeconds(15).toNanos();
        while (System.nanoTime() < deadline && !commentWasProjected(nextId)) {
            Thread.sleep(200);
        }
        assertTrue(commentWasProjected(nextId), "Both groups should process the valid record after quarantine");
        expectMetric("flowtrack_kafka_dead_letter_published_total 2.0");
    }

    private boolean commentWasProjected(UUID eventId) {
        return Boolean.TRUE.equals(db.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM issue_activity WHERE event_id = ?)
                    AND EXISTS (SELECT 1 FROM notifications WHERE event_id = ?)
                """, Boolean.class, eventId, eventId));
    }

    private static Map<String, Object> consumerSettings() {
        return Map.of("bootstrap.servers", broker.getBootstrapServers(),
                "group.id", "verify-" + UUID.randomUUID(),
                "auto.offset.reset", "earliest",
                "key.deserializer", StringDeserializer.class,
                "value.deserializer", StringDeserializer.class);
    }

    private String latestStatusEvent(long projectId) {
        return db.queryForObject("""
                SELECT envelope::text FROM outbox_events
                WHERE project_id = ? AND envelope->>'eventType' = 'ISSUE_STATUS_CHANGED'
                ORDER BY seq DESC LIMIT 1
                """, String.class, projectId);
    }

    private static Jwt testUser(String name) {
        return Jwt.withTokenValue("test").header("alg", "none").subject(UUID.randomUUID().toString())
                .claim("email", name + "@example.test").claim("preferred_username", name).build();
    }

    private void expectMetric(String sample) throws Exception {
        mvc.perform(get("/actuator/prometheus").with(httpBasic("prometheus", "test-scrape-password")))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString(sample)));
    }

    @Autowired com.flowtrack.activity.ActivityConsumer activityConsumer;
    @Autowired com.flowtrack.activity.ActivityController activity;
    @Autowired com.flowtrack.notifications.NotificationInbox inbox;
    @Autowired com.flowtrack.notifications.NotificationConsumer consumer;

    @Test
    void commitsAssignmentWhileBrokerIsDownAndDeliversSameIdsAfterRecovery() throws Exception {
        var alice = Jwt.withTokenValue("test").header("alg","none").subject(UUID.randomUUID().toString())
                .claim("email","alice@example.test").claim("preferred_username","alice").build();
        var project = projects.createProject("BOX","Outbox",null,alice);
        var projectId = project.getId();
        var userId = project.getCreatedBy().getId();
        tx.executeWithoutResult(status -> {
            issues.createIssue(projectId,"Discard",null,IssueType.TASK,null,userId,alice);
            status.setRollbackOnly();
        });
        assertEquals(0, db.queryForObject("select count(*) from outbox_events", Integer.class));

        var docker = DockerClientFactory.instance().client();
        docker.pauseContainerCmd(broker.getContainerId()).exec();
        try {
            issues.createIssue(projectId,"Deliver",null,IssueType.TASK,null,userId,alice);
            db.update("""
                    UPDATE outbox_events SET enqueued_at = now() - interval '6 minutes'
                    WHERE seq = (SELECT min(seq) FROM outbox_events WHERE project_id = ?)
                    """, projectId);
            assertFalse(publisher.publishNext());
            assertEquals(2,db.queryForObject("select count(*) from outbox_events where published_at is null",Integer.class));
            expectMetric("flowtrack_outbox_pending 2.0");
            expectMetric("flowtrack_outbox_publish_deferred_total 1.0");
            double oldestAge = metrics.get("flowtrack.outbox.oldest.pending").gauge().value();
            assertTrue(oldestAge >= 360, "Deferring publication should preserve the original enqueue time");
        } finally {
            docker.unpauseContainerCmd(broker.getContainerId()).exec();
        }
        var ids = db.queryForList("select event_id::text from outbox_events order by seq",String.class);
        var deadline = System.nanoTime()+Duration.ofSeconds(50).toNanos();
        while (System.nanoTime()<deadline && db.queryForObject("select count(*) from outbox_events where published_at is null",Integer.class)>0) {
            if (!publisher.publishNext()) Thread.sleep(200);
        }
        assertEquals(2,db.queryForObject("select count(*) from outbox_events where published_at is not null",Integer.class));
        expectMetric("flowtrack_outbox_pending 0.0");
        expectMetric("flowtrack_outbox_oldest_pending_seconds 0.0");
        try (var reader = new KafkaConsumer<String, String>(consumerSettings())) {
            reader.subscribe(List.of(IssueEvents.TOPIC));
            var seen = new LinkedHashMap<String,String>();
            deadline=System.nanoTime()+Duration.ofSeconds(20).toNanos();
            while (seen.size()<2 && System.nanoTime()<deadline) {
                for (var record : reader.poll(Duration.ofMillis(300))) {
                    assertEquals(projectId.toString(), record.key());
                    var event = json.readTree(record.value());
                    seen.put(event.get("eventId").asText(),event.get("eventType").asText());
                    if ("ISSUE_ASSIGNED".equals(event.get("eventType").asText()))
                        assertEquals(userId.longValue(), event.at("/data/newAssigneeId").asLong());
                }
            }
            UUID subject = UUID.fromString(alice.getSubject());
            deadline = System.nanoTime() + Duration.ofSeconds(20).toNanos();
            while (inbox.page(subject,Long.MAX_VALUE).unread()==0 && System.nanoTime()<deadline) Thread.sleep(200);
            var page = inbox.page(subject,Long.MAX_VALUE);
            assertEquals(1,page.unread());
            assertEquals("BOX-1",page.items().get(0).issueKey());
            long notificationId = page.items().get(0).id();
            UUID outsider = UUID.randomUUID();
            assertTrue(inbox.page(outsider,Long.MAX_VALUE).items().isEmpty());
            assertThrows(org.springframework.web.server.ResponseStatusException.class,()->inbox.markRead(outsider,notificationId));
            inbox.markRead(subject,notificationId);
            String replay = db.queryForObject("select envelope::text from outbox_events where event_id=?::uuid",String.class,ids.get(1));
            consumer.receive(replay);
            deadline = System.nanoTime()+Duration.ofSeconds(20).toNanos();
            while(activity.list(projectId,1,null,alice).items().size()<2 && System.nanoTime()<deadline) Thread.sleep(200);
            activityConsumer.receive(replay);
            var history=activity.list(projectId,1,null,alice).items();
            assertEquals(List.of("ISSUE_ASSIGNED","ISSUE_CREATED"),history.stream().map(e->e.kind()).toList());
            assertEquals("alice",history.get(0).target());
            assertEquals(1,activity.list(projectId,1,history.get(0).id(),alice).items().size());
            var stranger=Jwt.withTokenValue("test").header("alg","none").subject(UUID.randomUUID().toString())
                    .claim("email","unknown@example.test").build();
            assertThrows(org.springframework.security.access.AccessDeniedException.class,
                    ()->activity.list(projectId,1,null,stranger));
            var after = inbox.page(subject,Long.MAX_VALUE);
            assertEquals(1,after.items().size());
            assertTrue(after.items().get(0).read());
            assertEquals(0,after.unread());
            assertEquals(ids,List.copyOf(seen.keySet()));
            assertEquals(List.of("ISSUE_CREATED","ISSUE_ASSIGNED"),List.copyOf(seen.values()));
        }
    }
}
