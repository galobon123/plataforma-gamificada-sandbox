-- Preserve request correlation across outbox retries.
ALTER TABLE executions ADD COLUMN traceparent VARCHAR(55);
ALTER TABLE executions ADD COLUMN request_id VARCHAR(64);
ALTER TABLE outbox_messages ADD COLUMN traceparent VARCHAR(55);
ALTER TABLE outbox_messages ADD COLUMN request_id VARCHAR(64);
