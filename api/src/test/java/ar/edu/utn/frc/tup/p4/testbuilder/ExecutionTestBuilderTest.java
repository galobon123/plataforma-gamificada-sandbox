package ar.edu.utn.frc.tup.p4.testbuilder;

import ar.edu.utn.frc.tup.p4.executions.adapter.persistence.ExecutionEntity;
import ar.edu.utn.frc.tup.p4.executions.domain.Execution;
import ar.edu.utn.frc.tup.p4.executions.domain.ExecutionStatus;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class ExecutionTestBuilderTest {

    @Test
    @DisplayName("anExecution builds a QUEUED execution aggregate with defaults")
    void buildsQueuedExecution() {
        final Execution execution = ExecutionTestBuilder.anExecution().build();

        assertThat(execution.getId()).isNotBlank();
        assertThat(execution.getStatus()).isEqualTo(ExecutionStatus.QUEUED);
        assertThat(execution.getIdempotencyKey()).isEqualTo("idem-key-001");
        assertThat(execution.getProfileId()).isEqualTo("java21-junit");
        assertThat(execution.getStudentId()).isEqualTo("student-12345");
        assertThat(execution.getCourseId()).isEqualTo("course-prog4");
    }

    @Test
    @DisplayName("presets build executions in target statuses")
    void buildsExecutionsInPresets() {
        final Execution running = ExecutionTestBuilder.aRunningExecution().build();
        final Execution completed = ExecutionTestBuilder.aCompletedExecution().build();
        final Execution timeout = ExecutionTestBuilder.aTimedOutExecution().build();

        assertThat(running.getStatus()).isEqualTo(ExecutionStatus.RUNNING);
        assertThat(completed.getStatus()).isEqualTo(ExecutionStatus.COMPLETED);
        assertThat(timeout.getStatus()).isEqualTo(ExecutionStatus.TIMEOUT);
    }

    @Test
    @DisplayName("ExecutionEntityTestBuilder populates JPA entity fields")
    void buildsExecutionEntity() {
        final UUID id = UUID.randomUUID();
        final ExecutionEntity entity = ExecutionEntityTestBuilder.aCompletedEntity()
                .withId(id)
                .withIdempotencyKey("custom-key")
                .withCorrelation("student-99", "course-99")
                .withOutputs(0, "All tests passed", "")
                .withReports("[{\"name\":\"junit\",\"content\":\"dGVzdA==\"}]")
                .build();

        assertThat(entity.getId()).isEqualTo(id);
        assertThat(entity.getIdempotencyKey()).isEqualTo("custom-key");
        assertThat(entity.getStudentId()).isEqualTo("student-99");
        assertThat(entity.getCourseId()).isEqualTo("course-99");
        assertThat(entity.getStatus()).isEqualTo("COMPLETED");
        assertThat(entity.toDomain().getStatus()).isEqualTo(ExecutionStatus.COMPLETED);
        assertThat(entity.getToolExitCode()).isZero();
        assertThat(entity.getStdout()).isEqualTo("All tests passed");
        assertThat(entity.getReports()).contains("junit");
    }

    @Test
    @DisplayName("anInternalErrorEntity maps to the INTERNAL_ERROR domain status")
    void buildsInternalErrorEntity() {
        final ExecutionEntity entity = ExecutionEntityTestBuilder.anInternalErrorEntity().build();

        assertThat(entity.getStatus()).isEqualTo("INTERNAL_ERROR");
        assertThat(entity.toDomain().getStatus()).isEqualTo(ExecutionStatus.INTERNAL_ERROR);
    }
}
