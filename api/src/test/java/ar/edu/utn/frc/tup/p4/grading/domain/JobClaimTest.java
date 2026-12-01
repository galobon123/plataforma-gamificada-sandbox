package ar.edu.utn.frc.tup.p4.grading.domain;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JobClaimTest {

    @Test
    void isRunningForTheRunThatHoldsTheClaim() {
        assertTrue(new JobClaim("RUNNING", "run-1").isRunningFor("run-1"));
    }

    @Test
    void isNotRunningForAnotherRun() {
        assertFalse(new JobClaim("RUNNING", "run-1").isRunningFor("run-2"));
    }

    @Test
    void isNotRunningWhenTheStateIsNotRunning() {
        assertFalse(new JobClaim("COMPLETED", "run-1").isRunningFor("run-1"));
        assertFalse(new JobClaim("DISPATCHED", null).isRunningFor("run-1"));
    }

    @Test
    void isNullSafe() {
        assertFalse(new JobClaim(null, null).isRunningFor("run-1"));
        assertFalse(new JobClaim("RUNNING", null).isRunningFor("run-1"));
        assertFalse(new JobClaim("RUNNING", "run-1").isRunningFor(null));
    }

    @Test
    void isDispatchedOnlyForTheDispatchedState() {
        assertTrue(new JobClaim("DISPATCHED", null).isDispatched());
        assertFalse(new JobClaim("RUNNING", "run-1").isDispatched());
        assertFalse(new JobClaim("PENDING", null).isDispatched());
        assertFalse(new JobClaim(null, null).isDispatched());
    }

    @Test
    void requireRunningFor_runningSameRunPasses() {
        assertThatCode(() -> new JobClaim("RUNNING", "run-1").requireRunningFor(7L, "run-1"))
                .doesNotThrowAnyException();
    }

    @Test
    void requireRunningFor_runningOtherRunThrowsAlreadyClaimed() {
        assertThatThrownBy(() -> new JobClaim("RUNNING", "run-1").requireRunningFor(7L, "run-2"))
                .isInstanceOf(JobAlreadyClaimedException.class)
                .hasMessageNotContaining("run-1");
    }

    @Test
    void requireRunningFor_pendingThrowsNotReady() {
        assertThatThrownBy(() -> new JobClaim("PENDING", null).requireRunningFor(7L, "run-1"))
                .isInstanceOf(JobNotReadyException.class);
        assertThatThrownBy(() -> new JobClaim("PENDING", "run-1").requireRunningFor(7L, "run-1"))
                .isInstanceOf(JobNotReadyException.class)
                .hasMessageNotContaining("run-1");
    }

    @Test
    void isDispatchedFor_matchesRecordedRun() {
        assertTrue(new JobClaim("DISPATCHED", null, "run-1").isDispatchedFor("run-1"));
        assertFalse(new JobClaim("DISPATCHED", null, "run-1").isDispatchedFor("run-2"));
        assertFalse(new JobClaim("RUNNING", "run-1", "run-1").isDispatchedFor("run-1"));
        assertFalse(new JobClaim("PENDING", null, "run-1").isDispatchedFor("run-1"));
    }

    @Test
    void isDispatchedFor_withoutRecordedRunMatchesOnlyJenkinsRuns() {
        assertFalse(new JobClaim("DISPATCHED", null, null).isDispatchedFor("run-1"));
        assertFalse(new JobClaim("DISPATCHED", null, null).isDispatchedFor("123456"));
        assertFalse(new JobClaim("DISPATCHED", null, null).isDispatchedFor(null));
        assertTrue(new JobClaim("DISPATCHED", null, null).isDispatchedFor("jenkins:grade#7"));
    }

    @Test
    void requireRunningFor_dispatchedThrowsNotReadyWhenRunMatchesOrNull() {
        assertThatThrownBy(() -> new JobClaim("DISPATCHED", null).requireRunningFor(7L, "run-1"))
                .isInstanceOf(JobNotReadyException.class);
        assertThatThrownBy(() -> new JobClaim("DISPATCHED", null, "run-1").requireRunningFor(7L, "run-1"))
                .isInstanceOf(JobNotReadyException.class);
    }

    @Test
    void requireRunningFor_dispatchedThrowsAlreadyClaimedWhenRunDiffers() {
        assertThatThrownBy(() -> new JobClaim("DISPATCHED", null, "run-1").requireRunningFor(7L, "run-2"))
                .isInstanceOf(JobAlreadyClaimedException.class)
                .hasMessageNotContaining("run-1")
                .hasMessageNotContaining("run-2");
    }

    @Test
    void requireRunningFor_eachTerminalStateThrowsNotServable() {
        for (final String state : new String[] {"COMPLETED", "INFRA_FAILED", "TIMED_OUT"}) {
            assertThatThrownBy(() -> new JobClaim(state, "run-1").requireRunningFor(7L, "run-1"))
                    .as("state %s", state)
                    .isInstanceOf(JobNotServableException.class)
                    .hasMessageNotContaining("run-1");
        }
    }

    @Test
    void requireRunningFor_unknownAndNullStatesThrowNotServable() {
        for (final String state : new String[] {null, "WHAT", ""}) {
            assertThatThrownBy(() -> new JobClaim(state, "run-1").requireRunningFor(7L, "run-1"))
                    .as("state %s", state)
                    .isInstanceOf(JobNotServableException.class)
                    .hasMessageNotContaining("run-1");
        }
    }
}
