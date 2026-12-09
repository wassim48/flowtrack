ALTER TABLE outbox_events
    ADD COLUMN enqueued_at TIMESTAMPTZ NOT NULL DEFAULT now();

UPDATE outbox_events
SET enqueued_at = (envelope->>'occurredAt')::timestamptz
WHERE published_at IS NULL
  AND pg_input_is_valid(envelope->>'occurredAt', 'timestamp with time zone');

CREATE INDEX outbox_pending_enqueued ON outbox_events(enqueued_at) WHERE published_at IS NULL;
