CREATE TABLE executions (
    id UUID PRIMARY KEY,
    profile_id VARCHAR(50) NOT NULL,
    student_id VARCHAR(50) NOT NULL,
    course_id VARCHAR(50) NOT NULL,
    idempotency_key VARCHAR(100) UNIQUE NOT NULL,
    status VARCHAR(20) NOT NULL,
    tool_exit_code INTEGER,
    stdout TEXT,
    stderr TEXT,
    reports TEXT,
    created_at TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX idx_executions_student_id ON executions(student_id);
CREATE INDEX idx_executions_status ON executions(status);
