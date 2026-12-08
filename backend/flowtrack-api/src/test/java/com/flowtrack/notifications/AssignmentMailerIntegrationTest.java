package com.flowtrack.notifications;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.MailSendException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

@SpringBootTest(properties = "flowtrack.assignment-mail.enabled=true")
@Testcontainers
class AssignmentMailerIntegrationTest {
    @Container
    @ServiceConnection
    static final PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");

    @Autowired JdbcTemplate db;
    @Autowired NotificationConsumer consumer;
    @Autowired AssignmentMailer mailer;
    @MockitoBean JavaMailSender sender;

    @Test
    void queuesOnceRetriesAndSkipsRevokedRecipient() throws Exception {
        db.update("""
                INSERT INTO users(id, keycloak_id, email, display_name) VALUES
                  (1, gen_random_uuid(), 'alice@example.test', 'Alice'),
                  (2, gen_random_uuid(), 'bob@example.test', 'Bob')
                """);
        db.update("INSERT INTO projects(id, project_key, name, created_by) VALUES (1, 'DEMO', 'Demo', 1)");
        db.update("INSERT INTO project_members(project_id, user_id, project_role) VALUES (1, 2, 'MEMBER')");
        db.update("""
                INSERT INTO issues(id, project_id, issue_number, title, reporter_id, assignee_id)
                VALUES (1, 1, 1, 'First', 1, 2), (2, 1, 2, 'Second', 1, 2)
                """);

        String first = event(1);
        consumer.receive(first);
        consumer.receive(first);
        assertEquals(1, count("SELECT count(*) FROM assignment_mail"));
        assertEquals(1, count("SELECT count(*) FROM notifications"));

        doThrow(new MailSendException("SMTP unavailable")).doNothing().when(sender).send(any(SimpleMailMessage.class));
        mailer.deliverNext();
        assertEquals(1, count("SELECT count(*) FROM assignment_mail WHERE attempts = 1 AND finished_at IS NULL"));
        mailer.deliverNext(); // Retry stays scheduled for the future.
        verify(sender, times(1)).send(any(SimpleMailMessage.class));

        db.update("UPDATE assignment_mail SET next_attempt_at = now()");
        mailer.deliverNext();
        assertEquals(1, count("SELECT count(*) FROM assignment_mail WHERE finished_at IS NOT NULL"));

        consumer.receive(event(2));
        db.update("DELETE FROM project_members WHERE project_id = 1 AND user_id = 2");
        mailer.deliverNext();
        assertEquals(2, count("SELECT count(*) FROM assignment_mail WHERE finished_at IS NOT NULL"));
        verify(sender, times(2)).send(any(SimpleMailMessage.class));
    }

    private int count(String sql) {
        return db.queryForObject(sql, Integer.class);
    }

    private static String event(int issue) {
        return """
                {"eventType":"ISSUE_ASSIGNED","schemaVersion":1,
                 "eventId":"00000000-0000-0000-0000-00000000000%d","aggregateId":"%d",
                 "projectId":"1","actorId":"1","occurredAt":"2026-12-08T12:00:00Z",
                 "data":{"issueKey":"DEMO-%d","newAssigneeId":2}}
                """.formatted(issue, issue, issue);
    }
}
