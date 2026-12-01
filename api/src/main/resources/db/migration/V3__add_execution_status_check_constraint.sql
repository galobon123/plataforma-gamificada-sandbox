ALTER TABLE executions
    ADD CONSTRAINT chk_executions_status
    CHECK (status IN ('QUEUED', 'RUNNING', 'COMPLETED', 'TIMEOUT', 'MEMORY_LIMIT', 'INTERNAL_ERROR'));
