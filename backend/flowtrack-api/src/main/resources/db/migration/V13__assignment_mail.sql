CREATE TABLE assignment_mail (
    notification_id BIGINT PRIMARY KEY REFERENCES notifications(id) ON DELETE CASCADE,
    issue_id BIGINT NOT NULL,
    attempts INTEGER NOT NULL DEFAULT 0,
    next_attempt_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    finished_at TIMESTAMPTZ
);
CREATE INDEX assignment_mail_pending ON assignment_mail (next_attempt_at, notification_id)
    WHERE finished_at IS NULL;
