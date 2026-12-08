package com.flowtrack.notifications;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import java.time.OffsetDateTime;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.UUID;

@Component
public class NotificationConsumer {
    private final JdbcTemplate db;
    private final ObjectMapper json;

    private final boolean assignmentMailEnabled;

    public NotificationConsumer(JdbcTemplate db, ObjectMapper json,
            @Value("${flowtrack.assignment-mail.enabled:false}") boolean assignmentMailEnabled) {
        this.db = db;
        this.json = json;
        this.assignmentMailEnabled = assignmentMailEnabled;
    }

    @Transactional
    @KafkaListener(topics={"flowtrack.issue.events","flowtrack.comment.events"}, groupId="flowtrack-notifications-v1",
            autoStartup="${flowtrack.notifications.enabled:true}", properties="auto.offset.reset=earliest")
    public void receive(String raw) throws Exception {
        JsonNode event = json.readTree(raw);
        String eventType = event.required("eventType").asText();
        JsonNode data = event.path("data");
        String kind = switch (eventType) {
            case "ISSUE_ASSIGNED", "COMMENT_MENTIONED" -> eventType;
            case "ISSUE_STATUS_CHANGED" -> switch (data.path("newStatus").asText()) {
                case "REVIEW" -> "ISSUE_IN_REVIEW";
                case "DONE" -> "ISSUE_COMPLETED";
                default -> null;
            };
            default -> null;
        };
        if (kind == null) return;
        if (event.required("schemaVersion").asInt() != 1) {
            throw new IllegalArgumentException("Unsupported event version");
        }
        long actorId = Long.parseLong(event.required("actorId").asText());
        var recipients = new LinkedHashSet<Long>();
        switch (eventType) {
            case "ISSUE_ASSIGNED" -> addRecipient(recipients, data.required("newAssigneeId"));
            case "COMMENT_MENTIONED" -> addRecipient(recipients, data.required("recipientId"));
            case "ISSUE_STATUS_CHANGED" -> {
                // Old events do not carry these snapshots, so they produce no notifications.
                addRecipient(recipients, data.path("reporterId"));
                addRecipient(recipients, data.path("assigneeId"));
                recipients.remove(actorId);
            }
            default -> throw new IllegalStateException("Unhandled notification event");
        }
        if (recipients.isEmpty()) return;

        var eventId = UUID.fromString(event.required("eventId").asText());
        long projectId = Long.parseLong(event.required("projectId").asText());
        String issueKey = data.required("issueKey").asText();
        var occurredAt = OffsetDateTime.parse(event.required("occurredAt").asText());
        for (long recipient : recipients) {
            int inserted = db.update("""
                    INSERT INTO notifications(event_id,recipient_id,project_id,actor_id,issue_key,kind,occurred_at)
                    VALUES (?,?,?,?,?,?,?) ON CONFLICT(event_id,recipient_id) DO NOTHING
                    """, eventId, recipient, projectId, actorId, issueKey, kind, occurredAt);
            if (assignmentMailEnabled && inserted == 1 && eventType.equals("ISSUE_ASSIGNED")
                    && recipient != actorId) {
                long issueId = Long.parseLong(event.required("aggregateId").asText());
                db.update("""
                        INSERT INTO assignment_mail(notification_id, issue_id)
                        SELECT id, ? FROM notifications WHERE event_id = ? AND recipient_id = ?
                        """, issueId, eventId, recipient);
            }
        }
    }

    private static void addRecipient(Set<Long> recipients, JsonNode recipient) {
        if (recipient.isIntegralNumber()) recipients.add(recipient.longValue());
    }
}
