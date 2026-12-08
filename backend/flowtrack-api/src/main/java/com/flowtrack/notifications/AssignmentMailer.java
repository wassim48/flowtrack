package com.flowtrack.notifications;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.MailException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@ConditionalOnProperty(name = "flowtrack.assignment-mail.enabled", havingValue = "true")
class AssignmentMailer {
    private static final Logger LOG = LoggerFactory.getLogger(AssignmentMailer.class);

    private final JdbcTemplate db;
    private final JavaMailSender sender;
    private final String from;
    private final String appUrl;

    AssignmentMailer(JdbcTemplate db, JavaMailSender sender,
            @Value("${flowtrack.assignment-mail.from:flowtrack@example.test}") String from,
            @Value("${flowtrack.frontend-origin:http://localhost:5173}") String appUrl) {
        this.db = db;
        this.sender = sender;
        this.from = from;
        this.appUrl = appUrl;
    }

    private record Delivery(long id, String email, String issueKey) {}

    @Scheduled(fixedDelayString = "${flowtrack.assignment-mail.poll-ms:1000}")
    @Transactional
    public void deliverNext() {
        var pending = db.query("""
                SELECT q.notification_id, n.issue_key, u.email
                FROM assignment_mail q
                JOIN notifications n ON n.id = q.notification_id
                LEFT JOIN issues i ON i.id = q.issue_id AND i.project_id = n.project_id
                                      AND i.assignee_id = n.recipient_id
                LEFT JOIN project_members m ON m.project_id = n.project_id AND m.user_id = n.recipient_id
                                             AND m.project_role IN ('PROJECT_ADMIN', 'MEMBER')
                LEFT JOIN users u ON u.id = m.user_id AND u.active AND i.id IS NOT NULL
                WHERE q.finished_at IS NULL AND q.next_attempt_at <= now()
                ORDER BY q.next_attempt_at, q.notification_id LIMIT 1 FOR UPDATE OF q SKIP LOCKED
                """, (rs, row) -> new Delivery(rs.getLong(1), rs.getString("email"), rs.getString("issue_key")));
        if (pending.isEmpty()) return;

        var delivery = pending.getFirst();
        if (delivery.email() != null && !delivery.email().isBlank()) {
            var message = new SimpleMailMessage();
            message.setFrom(from);
            message.setTo(delivery.email());
            message.setSubject("FlowTrack : ticket " + delivery.issueKey() + " assigné");
            message.setText("Le ticket " + delivery.issueKey() + " vous a été assigné.\n\nOuvrir FlowTrack : " + appUrl);
            try {
                sender.send(message);
            } catch (MailException failure) {
                db.update("""
                        UPDATE assignment_mail
                        SET attempts = attempts + 1,
                            next_attempt_at = clock_timestamp() + INTERVAL '1 minute'
                        WHERE notification_id = ?
                        """, delivery.id());
                LOG.warn("Assignment email deferred for notification {} ({})",
                        delivery.id(), failure.getClass().getSimpleName());
                return;
            }
        }
        db.update("UPDATE assignment_mail SET finished_at = clock_timestamp() WHERE notification_id = ?",
                delivery.id());
    }
}
