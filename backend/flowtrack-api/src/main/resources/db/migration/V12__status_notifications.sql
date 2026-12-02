ALTER TABLE notifications DROP CONSTRAINT notifications_kind_check;
ALTER TABLE notifications ADD CONSTRAINT notifications_kind_check
    CHECK (kind IN ('ISSUE_ASSIGNED', 'COMMENT_MENTIONED', 'ISSUE_IN_REVIEW', 'ISSUE_COMPLETED'));
