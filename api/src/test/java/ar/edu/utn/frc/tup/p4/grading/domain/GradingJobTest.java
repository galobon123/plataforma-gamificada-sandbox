package ar.edu.utn.frc.tup.p4.grading.domain;

import ar.edu.utn.frc.tup.p4.executions.domain.FailureCause;
import ar.edu.utn.frc.tup.p4.executions.domain.RepoRef;

import ar.edu.utn.frc.tup.p4.executions.domain.GradingJobState;

import ar.edu.utn.frc.tup.p4.executions.domain.GradingInputs;

import ar.edu.utn.frc.tup.p4.testbuilder.TestBuilders;

import org.junit.jupiter.api.DisplayName;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * State machine of HU-2.1-T2, verified against the Criterios de Aceptacion
 * of E2: CA1 (born PENDING), CA2 (no edge out of a terminal state) and the
 * coordinator edges of the transition table (lines 24-30 of the spec).
 */
class GradingJobTest {

    private static final UUID EXECUTION_ID = UUID.fromString("11111111-2222-3333-4444-555555555555");
    private static final Instant T0 = Instant.parse("2026-10-01T10:00:00Z");
    private static final Instant T1 = Instant.parse("2026-10-01T10:05:00Z");
    private static final Instant T2 = Instant.parse("2026-10-01T10:10:00Z");

    @Test
    @DisplayName("CA1: every job is born in PENDING")
    void bornPending() {
        GradingJob job = GradingJob.pending(7L, EXECUTION_ID);

        assertEquals(GradingJobState.PENDING, job.getState());
        assertEquals(7L, job.getJobId());
        assertEquals(EXECUTION_ID, job.getExecutionId());
    }

    @Test
    @DisplayName("HU-2.3-T3: a job carries the download attempts already spent")
    void carriesTheRetryCount() {
        GradingInputs inputs = new GradingInputs(new RepoRef("o/a", "a".repeat(40)), new RepoRef("o/t", "b".repeat(40)), "ej1");

        assertEquals(0, GradingJob.pending(7L, EXECUTION_ID).getRetryCount());
        assertEquals(2, GradingJob.pending(7L, EXECUTION_ID, inputs, 2).getRetryCount());
    }

    @Test
    @DisplayName("HU-9.2-T4: a dry-run job carries the draft config; the other factories leave it null")
    void carriesTheDraftConfigOfADryRun() {
        GradingInputs inputs = new GradingInputs(new RepoRef("o/a", "a".repeat(40)), new RepoRef("o/t", "b".repeat(40)), "ej1");

        GradingJob dryRun = GradingJob.pending(7L, EXECUTION_ID, inputs, 1, "schemaVersion: 1\n");

        assertTrue(dryRun.isDryRun());
        assertEquals("schemaVersion: 1\n", dryRun.getDraftConfig());
        assertEquals(1, dryRun.getRetryCount());
        assertFalse(GradingJob.pending(7L, EXECUTION_ID).isDryRun());
        assertFalse(GradingJob.pending(7L, EXECUTION_ID, inputs).isDryRun());
        assertFalse(GradingJob.pending(7L, EXECUTION_ID, inputs, 2).isDryRun());
        assertNull(GradingJob.pending(7L, EXECUTION_ID, inputs, 2).getDraftConfig());
        assertFalse(GradingJob.dispatched(7L, EXECUTION_ID).isDryRun());
        assertFalse(GradingJob.running(7L, EXECUTION_ID).isDryRun());
    }

    @Test
    @DisplayName("Happy path: PENDING -> DISPATCHED -> RUNNING -> COMPLETED")
    void gradesAndCompletes() {
        GradingJob job = GradingJob.pending(8L, EXECUTION_ID);

        job.markDispatched(T0);
        job.claim("run-1", 1, T1);
        job.acceptResult("{\"status\":\"passed\"}", new BigDecimal("85"), new BigDecimal("100"), T2);

        assertEquals(GradingJobState.COMPLETED, job.getState());
    }

    @Test
    @DisplayName("Escenario 2 (CA2): a completed job cannot be claimed again")
    void completedRejectsGoingBackToRunning() {
        GradingJob job = TestBuilders.aCompletedJob()
                .withJobId(9L)
                .withExecutionId(EXECUTION_ID)
                .withDispatchedAt(T0)
                .withClaimedRunId("run-1")
                .withClaimedRunAttempt(1)
                .withClaimedAt(T1)
                .withResult("{\"status\":\"passed\"}")
                .withScores(new BigDecimal("10"), new BigDecimal("10"))
                .withCompletedAt(T2)
                .build();

        assertThrows(IllegalJobStateException.class, () -> job.claim("run-2", 1, T2));

        assertEquals(GradingJobState.COMPLETED, job.getState());
    }

    @Test
    @DisplayName("markInfraFailed keeps the detail and truncates it to 500 characters")
    void markInfraFailedKeepsAndTruncatesTheDetail() {
        GradingJob shortDetail = GradingJob.pending(20L, EXECUTION_ID);
        shortDetail.markInfraFailed(T0, FailureCause.DOWNLOAD_REJECTED, "download rejected: HTTP 403");
        GradingJob exact = GradingJob.pending(21L, EXECUTION_ID);
        exact.markInfraFailed(T0, FailureCause.DOWNLOAD_REJECTED, "a".repeat(500));
        GradingJob tooLong = GradingJob.pending(22L, EXECUTION_ID);
        tooLong.markInfraFailed(T0, FailureCause.DOWNLOAD_REJECTED, "b".repeat(501));

        assertEquals("download rejected: HTTP 403", shortDetail.getFailureDetail());
        assertEquals(500, exact.getFailureDetail().length());
        assertEquals("b".repeat(500), tooLong.getFailureDetail());
        assertEquals(FailureCause.DOWNLOAD_REJECTED, tooLong.getFailureCause());
    }

    @Test
    @DisplayName("the overloads without a detail leave it null")
    void markInfraFailedOverloadsWithoutDetailLeaveItNull() {
        GradingJob noCause = GradingJob.pending(23L, EXECUTION_ID);
        noCause.markInfraFailed(T0);
        GradingJob withCause = GradingJob.pending(24L, EXECUTION_ID);
        withCause.markInfraFailed(T0, FailureCause.DOWNLOAD_REJECTED);
        GradingJob nullDetail = GradingJob.pending(25L, EXECUTION_ID);
        nullDetail.markInfraFailed(T0, FailureCause.DOWNLOAD_REJECTED, null);

        assertNull(noCause.getFailureDetail());
        assertNull(withCause.getFailureDetail());
        assertNull(nullDetail.getFailureDetail());
    }

    @Test
    @DisplayName("CA2: a terminal job stays terminal for every other edge")
    void terminalStatesNeverReopen() {
        GradingJob infraFailed = GradingJob.pending(10L, EXECUTION_ID);
        infraFailed.markInfraFailed(T0);
        GradingJob timedOut = TestBuilders.aTimedOutJob()
                .withJobId(11L)
                .withExecutionId(EXECUTION_ID)
                .withDispatchedAt(T0)
                .withClaimedAt(T0)
                .withCompletedAt(T1)
                .build();
        GradingJob completed = TestBuilders.aCompletedJob()
                .withJobId(17L)
                .withExecutionId(EXECUTION_ID)
                .withDispatchedAt(T0)
                .withClaimedRunId("run-1")
                .withClaimedRunAttempt(1)
                .withClaimedAt(T1)
                .withResult("{\"status\":\"passed\"}")
                .withScores(BigDecimal.ONE, BigDecimal.TEN)
                .withCompletedAt(T2)
                .build();

        assertThrows(IllegalJobStateException.class, () -> infraFailed.markDispatched(T2));
        assertThrows(IllegalJobStateException.class, () -> timedOut.claim("run-2", 1, T2));
        assertThrows(IllegalJobStateException.class, () -> completed.markInfraFailed(T2));

        assertEquals(GradingJobState.INFRA_FAILED, infraFailed.getState());
        assertEquals(GradingJobState.TIMED_OUT, timedOut.getState());
        assertEquals(GradingJobState.COMPLETED, completed.getState());
    }


    @Test
    @DisplayName("CA2: PENDING cannot jump straight to RUNNING")
    void pendingCannotClaimBeforeDispatch() {
        GradingJob job = GradingJob.pending(12L, EXECUTION_ID);

        assertThrows(IllegalJobStateException.class, () -> job.claim("run-1", 1, T0));

        assertEquals(GradingJobState.PENDING, job.getState());
    }

    @Test
    @DisplayName("Coordinator: a failed download takes the job out of PENDING")
    void pendingGoesInfraFailedWhenTheDownloadGivesUp() {
        GradingJob job = GradingJob.pending(13L, EXECUTION_ID);

        assertDoesNotThrow(() -> job.markInfraFailed(T1));

        assertEquals(GradingJobState.INFRA_FAILED, job.getState());
    }

    @Test
    @DisplayName("HU-2.4: DISPATCHED without manifest is infra failure, never TIMED_OUT")
    void dispatchedGoesInfraFailedNotTimedOut() {
        GradingJob noManifest = GradingJob.pending(14L, EXECUTION_ID);
        GradingJob timeoutAttempt = GradingJob.pending(15L, EXECUTION_ID);
        noManifest.markDispatched(T0);
        timeoutAttempt.markDispatched(T0);

        assertDoesNotThrow(() -> noManifest.markInfraFailed(T1));
        assertThrows(IllegalJobStateException.class, () -> timeoutAttempt.markTimedOut(T1));

        assertEquals(GradingJobState.INFRA_FAILED, noManifest.getState());
        assertEquals(GradingJobState.DISPATCHED, timeoutAttempt.getState());
        assertNull(timeoutAttempt.getCompletedAt());
    }

    @Test
    @DisplayName("Coordinator: a run that outlives its window is timed out from RUNNING")
    void runningGoesTimedOut() {
        GradingJob job = GradingJob.pending(16L, EXECUTION_ID);
        job.markDispatched(T0);
        job.claim("run-1", 1, T1);

        assertDoesNotThrow(() -> job.markTimedOut(T2));

        assertEquals(GradingJobState.TIMED_OUT, job.getState());
    }

    @Test
    @DisplayName("HU-2.4-T1: job created in DISPATCHED state")
    void dispatchedFactoryCreatesJobInDispatchedState() {
        GradingJob job = GradingJob.dispatched(18L, EXECUTION_ID, T0);

        assertEquals(GradingJobState.DISPATCHED, job.getState());
        assertEquals(18L, job.getJobId());
        assertEquals(EXECUTION_ID, job.getExecutionId());
        assertEquals(T0, job.getDispatchedAt());

        assertDoesNotThrow(() -> job.markInfraFailed(T1));
        assertEquals(GradingJobState.INFRA_FAILED, job.getState());
        assertEquals(T1, job.getCompletedAt());
    }

    @Test
    @DisplayName("HU-2.4-T2: job created in RUNNING state")
    void runningFactoryCreatesJobInRunningState() {
        GradingJob job = GradingJob.running(19L, EXECUTION_ID, T0);

        assertEquals(GradingJobState.RUNNING, job.getState());
        assertEquals(19L, job.getJobId());
        assertEquals(EXECUTION_ID, job.getExecutionId());
        assertEquals(T0, job.getClaimedAt());

        assertDoesNotThrow(() -> job.markTimedOut(T1));
        assertEquals(GradingJobState.TIMED_OUT, job.getState());
        assertEquals(T1, job.getCompletedAt());
    }

    @Test
    @DisplayName("HU-2.4-T2: job created in RUNNING state without claimedAt")
    void runningFactoryWithoutClaimedAt() {
        GradingJob job = GradingJob.running(20L, EXECUTION_ID);

        assertEquals(GradingJobState.RUNNING, job.getState());
        assertEquals(20L, job.getJobId());
        assertEquals(EXECUTION_ID, job.getExecutionId());
    }

    @Test
    @DisplayName("HU-5.6-T8: a DISPATCHED job goes back to PENDING and counts the redispatch")
    void dispatchedJobIsRedispatchedToPending() {
        GradingJob job = GradingJob.dispatched(30L, EXECUTION_ID, T0);

        job.markRedispatched();

        assertEquals(GradingJobState.PENDING, job.getState());
        assertEquals(1, job.getRedispatchCount());
        assertNull(job.getDispatchedAt());
    }

    @Test
    @DisplayName("HU-5.6-T8: a PENDING job counts the redispatch and resets its dispatch attempts")
    void pendingJobCountsTheRedispatch() {
        GradingJob job = GradingJob.pending(31L, EXECUTION_ID, null, new JobAttempts(0, 3), null);

        job.markRedispatched();

        assertEquals(GradingJobState.PENDING, job.getState());
        assertEquals(1, job.getRedispatchCount());
        assertEquals(0, job.getDispatchRetryCount());
    }

    @Test
    @DisplayName("HU-5.6-T8: a RUNNING job cannot be redispatched")
    void runningJobCannotBeRedispatched() {
        GradingJob job = GradingJob.running(32L, EXECUTION_ID, T1);

        assertThrows(IllegalJobStateException.class, job::markRedispatched);

        assertEquals(GradingJobState.RUNNING, job.getState());
        assertEquals(0, job.getRedispatchCount());
    }

    @Test
    @DisplayName("HU-5.6-T8: the redispatch count loaded from the row is kept")
    void redispatchCountComesFromTheRow() {
        GradingJob job = GradingJob.pending(33L, EXECUTION_ID, null, new JobAttempts(0, 0, 1), null);

        assertEquals(1, job.getRedispatchCount());
    }

    @Test
    @DisplayName("Running timeout retry: a RUNNING job goes back to PENDING and increments infraRetryCount")
    void runningJobIsRetriedToPendingOnce() {
        GradingJob job = GradingJob.running(34L, EXECUTION_ID, T1);

        job.markRetriedFromRunning();

        assertEquals(GradingJobState.PENDING, job.getState());
        assertEquals(1, job.getInfraRetryCount());
        assertEquals(0, job.getDispatchRetryCount());
    }

    @Test
    @DisplayName("Running timeout retry: non-RUNNING jobs cannot be retried from running")
    void nonRunningJobCannotBeRetriedFromRunning() {
        GradingJob pending = GradingJob.pending(35L, EXECUTION_ID);
        assertThrows(IllegalJobStateException.class, pending::markRetriedFromRunning);
        assertEquals(GradingJobState.PENDING, pending.getState());
        assertEquals(0, pending.getInfraRetryCount());

        GradingJob dispatched = GradingJob.dispatched(36L, EXECUTION_ID, T0);
        assertThrows(IllegalJobStateException.class, dispatched::markRetriedFromRunning);
        assertEquals(GradingJobState.DISPATCHED, dispatched.getState());
        assertEquals(0, dispatched.getInfraRetryCount());

        GradingJob timedOut = GradingJob.running(37L, EXECUTION_ID, T1).withInfraRetryCount(1);
        timedOut.markTimedOut(T2);
        assertThrows(IllegalJobStateException.class, timedOut::markRetriedFromRunning);
        assertEquals(GradingJobState.TIMED_OUT, timedOut.getState());
        assertEquals(1, timedOut.getInfraRetryCount());
    }
}
