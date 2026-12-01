package ar.edu.utn.frc.tup.p4.testbuilder;

import ar.edu.utn.frc.tup.p4.grading.domain.JobAlreadyClaimedException;
import ar.edu.utn.frc.tup.p4.grading.domain.JobClaim;
import ar.edu.utn.frc.tup.p4.grading.domain.JobNotReadyException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class JobClaimTestBuilderTest {

    private static final long JOB_ID = 42L;

    @Test
    @DisplayName("Default builder produces an unclaimed DISPATCHED claim bound to its workflow run")
    void defaultBuilderProducesDispatchedClaim() {
        JobClaim claim = TestBuilders.aJobClaim().build();

        assertThat(claim.state()).isEqualTo("DISPATCHED");
        assertThat(claim.claimedRunId()).isNull();
        assertThat(claim.workflowRunId()).isEqualTo("run-1001");
        assertThat(claim.isDispatchedFor("run-1001")).isTrue();
        assertThat(claim.isDispatchedFor("run-other")).isFalse();
    }

    @Test
    @DisplayName("Already-claimed preset is RUNNING for its own run and rejects any other run")
    void alreadyClaimedPresetIsRunningForItsRun() {
        JobClaim claim = JobClaimTestBuilder.anAlreadyClaimedJob("run-7").build();

        assertThat(claim.state()).isEqualTo("RUNNING");
        assertThat(claim.isRunningFor("run-7")).isTrue();
        assertThatCode(() -> claim.requireRunningFor(JOB_ID, "run-7")).doesNotThrowAnyException();
        assertThatThrownBy(() -> claim.requireRunningFor(JOB_ID, "run-other"))
                .isInstanceOf(JobAlreadyClaimedException.class);
    }

    @Test
    @DisplayName("Pending preset has no run ids and is reported as not ready")
    void pendingPresetIsNotReady() {
        JobClaim claim = JobClaimTestBuilder.aPendingClaim().build();

        assertThat(claim.state()).isEqualTo("PENDING");
        assertThat(claim.claimedRunId()).isNull();
        assertThat(claim.workflowRunId()).isNull();
        assertThatThrownBy(() -> claim.requireRunningFor(JOB_ID, "run-1"))
                .isInstanceOf(JobNotReadyException.class);
    }

    @Test
    @DisplayName("Custom attributes are properly mapped")
    void customAttributesAreMapped() {
        JobClaim claim = TestBuilders.aJobClaim()
                .withState("RUNNING")
                .withClaimedRunId("run-9")
                .withWorkflowRunId("run-8")
                .build();

        assertThat(claim).isEqualTo(new JobClaim("RUNNING", "run-9", "run-8"));
    }
}
