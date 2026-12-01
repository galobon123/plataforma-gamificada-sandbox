package ar.edu.utn.frc.tup.p4.testbuilder;

import ar.edu.utn.frc.tup.p4.executions.domain.GradingJobState;
import ar.edu.utn.frc.tup.p4.grading.adapter.persistence.GradingJobEntity;
import ar.edu.utn.frc.tup.p4.grading.domain.GradingJob;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class GradingJobTestBuilderTest {

    @Test
    @DisplayName("aGradingJob builds a valid PENDING job with expected defaults")
    void buildsPendingJobWithDefaults() {
        final GradingJob job = GradingJobTestBuilder.aGradingJob().build();

        assertThat(job.getJobId()).isEqualTo(42L);
        assertThat(job.getState()).isEqualTo(GradingJobState.PENDING);
        assertThat(job.getExecutionId()).isNotNull();
        assertThat(job.getInputs()).isNotNull();
        assertThat(job.getRetryCount()).isZero();
        assertThat(job.getClaimedRunId()).isNull();
    }

    @Test
    @DisplayName("aDispatchedJob builds a job transitioned to DISPATCHED")
    void buildsDispatchedJob() {
        final Instant when = Instant.now();
        final GradingJob job = GradingJobTestBuilder.aDispatchedJob()
                .withJobId(99L)
                .withDispatchedAt(when)
                .build();

        assertThat(job.getJobId()).isEqualTo(99L);
        assertThat(job.getState()).isEqualTo(GradingJobState.DISPATCHED);
        assertThat(job.getDispatchedAt()).isEqualTo(when);
    }

    @Test
    @DisplayName("aRunningJob builds a claimed job in RUNNING state")
    void buildsRunningJob() {
        final Instant claimedWhen = Instant.now();
        final GradingJob job = GradingJobTestBuilder.aRunningJob()
                .withClaimedRunId("run-alpha")
                .withClaimedRunAttempt(2)
                .withClaimedAt(claimedWhen)
                .build();

        assertThat(job.getState()).isEqualTo(GradingJobState.RUNNING);
        assertThat(job.getClaimedRunId()).isEqualTo("run-alpha");
        assertThat(job.getClaimedRunAttempt()).isEqualTo(2);
        assertThat(job.getClaimedAt()).isEqualTo(claimedWhen);
    }

    @Test
    @DisplayName("aCompletedJob builds a job with accepted results")
    void buildsCompletedJob() {
        final Instant completedWhen = Instant.now();
        final GradingJob job = GradingJobTestBuilder.aCompletedJob()
                .withResult("{\"passed\":true}")
                .withScores(new BigDecimal("8.5"), new BigDecimal("10.0"))
                .withCompletedAt(completedWhen)
                .build();

        assertThat(job.getState()).isEqualTo(GradingJobState.COMPLETED);
        assertThat(job.getResult()).isEqualTo("{\"passed\":true}");
        assertThat(job.getScoreEarned()).isEqualTo(new BigDecimal("8.5"));
        assertThat(job.getScoreMax()).isEqualTo(new BigDecimal("10.0"));
        assertThat(job.getCompletedAt()).isEqualTo(completedWhen);
    }

    @Test
    @DisplayName("anInfraFailedJob transitions directly from PENDING to INFRA_FAILED")
    void buildsInfraFailedJob() {
        final Instant when = Instant.now();
        final GradingJob job = GradingJobTestBuilder.anInfraFailedJob()
                .withCompletedAt(when)
                .build();

        assertThat(job.getState()).isEqualTo(GradingJobState.INFRA_FAILED);
        assertThat(job.getCompletedAt()).isEqualTo(when);
    }

    @Test
    @DisplayName("aTimedOutJob transitions from RUNNING to TIMED_OUT")
    void buildsTimedOutJob() {
        final Instant when = Instant.now();
        final GradingJob job = GradingJobTestBuilder.aTimedOutJob()
                .withCompletedAt(when)
                .build();

        assertThat(job.getState()).isEqualTo(GradingJobState.TIMED_OUT);
        assertThat(job.getClaimedRunId()).isNotNull();
        assertThat(job.getClaimedAt()).isNotNull();
        assertThat(job.getCompletedAt()).isEqualTo(when);
    }

    @Test
    @DisplayName("GradingJobEntityTestBuilder populates all JPA fields")
    void buildsGradingJobEntityWithFields() {
        final UUID execId = UUID.randomUUID();
        final byte[] source = "source-tar".getBytes();
        final byte[] tests = "tests-tar".getBytes();

        final GradingJobEntity entity = GradingJobEntityTestBuilder.aCompletedEntity()
                .withJobId(1234L)
                .withExecutionId(execId)
                .withAttemptId("att-xyz")
                .withProfileId("custom-profile")
                .withWorkflowRunId("workflow-777")
                .withClaim("run-999", 3)
                .withTarballs(source, tests)
                .withScores(new BigDecimal("10.0"), new BigDecimal("10.0"))
                .build();

        assertThat(entity.getJobId()).isEqualTo(1234L);
        assertThat(entity.getExecutionId()).isEqualTo(execId);
        assertThat(entity.getAttemptId()).isEqualTo("att-xyz");
        assertThat(entity.getProfileId()).isEqualTo("custom-profile");
        assertThat(entity.getState()).isEqualTo("COMPLETED");
        assertThat(entity.getWorkflowRunId()).isEqualTo("workflow-777");
        assertThat(entity.getClaimedRunId()).isEqualTo("run-999");
        assertThat(entity.getClaimedRunAttempt()).isEqualTo(3);
        assertThat(entity.getSourceTarball()).isEqualTo(source);
        assertThat(entity.getTestsTarball()).isEqualTo(tests);
        assertThat(entity.getScoreEarned()).isEqualTo(new BigDecimal("10.0"));
    }
}
