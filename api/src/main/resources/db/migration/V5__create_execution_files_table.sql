CREATE TABLE execution_files (
    id BIGSERIAL PRIMARY KEY,
    execution_id UUID NOT NULL REFERENCES executions(id) ON DELETE CASCADE,
    path VARCHAR(500) NOT NULL,
    role VARCHAR(20) NOT NULL,
    content TEXT NOT NULL,
    CONSTRAINT uq_execution_files_execution_id_path UNIQUE (execution_id, path)
);

CREATE INDEX idx_execution_files_execution_id ON execution_files(execution_id);
