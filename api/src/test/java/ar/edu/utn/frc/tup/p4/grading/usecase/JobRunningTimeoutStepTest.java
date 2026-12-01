package ar.edu.utn.frc.tup.p4.grading.usecase;

import ar.edu.utn.frc.tup.p4.executions.domain.GradingJobState;
import ar.edu.utn.frc.tup.p4.grading.domain.GradingJob;
import ar.edu.utn.frc.tup.p4.grading.domain.port.GradingJobWriter;
import ar.edu.utn.frc.tup.p4.grading.domain.port.GradingPipeline;
import ar.edu.utn.frc.tup.p4.grading.domain.port.PipelineTargets;
import ar.edu.utn.frc.tup.p4.grading.domain.target.PipelineTarget;
import ar.edu.utn.frc.tup.p4.grading.domain.target.PipelineTargetKind;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class JobRunningTimeoutStepTest {

    private static final Instant NOW = Instant.parse("2026-10-09T10:00:00Z");
    private static final UUID EXECUTION_ID = UUID.fromString("11111111-2222-3333-4444-555555555555");

    private GradingJobWriter writer;
    private GradingPipeline pipeline;
    private PipelineTargets targets;
    private static final PipelineTarget TARGET = new PipelineTarget(1L, "default", PipelineTargetKind.GITHUB_ACTIONS,
            "org/tests", "workflow.yml", "main", null, "env:GITHUB_TOKEN", null, null, true, true, null, null, "test");
    private static final PipelineTarget JENKINS_TARGET = new PipelineTarget(2L, "jenkins", PipelineTargetKind.JENKINS,
            "org/tests", "grading/Jenkinsfile", "main", "https://jenkins.example.edu", "env:JENKINS_TOKEN",
            null, null, true, true, null, null, "test");
    private PipelineRouter router;
    private Clock clock;
    private JobRunningTimeoutStep step;

    @BeforeEach
    void setUp() {
        writer = mock(GradingJobWriter.class);
        pipeline = mock(GradingPipeline.class, org.mockito.Mockito.CALLS_REAL_METHODS);
        when(pipeline.kind()).thenReturn(PipelineTargetKind.GITHUB_ACTIONS);
        targets = org.mockito.Mockito.mock(PipelineTargets.class);
        org.mockito.Mockito.when(targets.findByJobId(42L)).thenReturn(java.util.Optional.of(TARGET));
        router = new PipelineRouter(List.of(pipeline), targets);
        clock = Clock.fixed(NOW, ZoneOffset.UTC);
        step = new JobRunningTimeoutStep(writer, router, clock);
    }

    @Test
    @DisplayName("Constructor rejects null arguments")
    void constructorRejectsNulls() {
        assertThrows(NullPointerException.class, () -> new JobRunningTimeoutStep(null, router, clock));
        assertThrows(NullPointerException.class, () -> new JobRunningTimeoutStep(writer, null, clock));
        assertThrows(NullPointerException.class, () -> new JobRunningTimeoutStep(writer, router, null));
    }

    @Test
    @DisplayName("Process rejects null job")
    void processRejectsNullJob() {
        assertThrows(NullPointerException.class, () -> step.process(null));
    }

    @Test
    @DisplayName("Winning write (retry exhausted): job transitions to TIMED_OUT and pipeline cancels")
    void processWinsWriteAndCancels() {
        final GradingJob job = GradingJob.running(42L, EXECUTION_ID, NOW.minusSeconds(300))
                .withInfraRetryCount(1);
        when(writer.markTimedOutFromRunning(job)).thenReturn(true);

        step.process(job);

        assertEquals(GradingJobState.TIMED_OUT, job.getState());
        assertEquals(ar.edu.utn.frc.tup.p4.executions.domain.FailureCause.RUN_TIMED_OUT, job.getFailureCause());
        assertEquals(NOW, job.getCompletedAt());
        verify(writer, never()).markRetriedFromRunning(job);
        verify(writer).markTimedOutFromRunning(job);
        verify(pipeline).cancel(42L, TARGET);
    }

    @Test
    @DisplayName("Losing write race on TIMED_OUT: does not cancel pipeline")
    void processLosesWriteRace() {
        final GradingJob job = GradingJob.running(42L, EXECUTION_ID, NOW.minusSeconds(300))
                .withInfraRetryCount(1);
        when(writer.markTimedOutFromRunning(job)).thenReturn(false);

        step.process(job);

        assertEquals(GradingJobState.TIMED_OUT, job.getState());
        verify(writer).markTimedOutFromRunning(job);
        verify(pipeline, never()).cancel(anyLong(), org.mockito.ArgumentMatchers.any());
    }

    @Test
    @DisplayName("Pipeline cancel failure is isolated and does not throw")
    void pipelineCancelFailureDoesNotThrow() {
        final GradingJob job = GradingJob.running(42L, EXECUTION_ID, NOW.minusSeconds(300))
                .withInfraRetryCount(1);
        when(writer.markTimedOutFromRunning(job)).thenReturn(true);
        doThrow(new RuntimeException("Runner unavailable")).when(pipeline).cancel(42L, TARGET);

        step.process(job);

        verify(pipeline).cancel(42L, TARGET);
    }

    @Test
    @DisplayName("In-flight switch: cancels through the pipeline of the job's kind, not the configured one")
    void cancelsThroughThePipelineOfTheJobKind() {
        final GradingPipeline jenkins = mock(GradingPipeline.class, org.mockito.Mockito.CALLS_REAL_METHODS);
        when(jenkins.kind()).thenReturn(PipelineTargetKind.JENKINS);
        final JobRunningTimeoutStep switched = new JobRunningTimeoutStep(writer,
                new PipelineRouter(List.of(pipeline, jenkins), targets), clock);
        final GradingJob job = GradingJob.running(42L, EXECUTION_ID, NOW.minusSeconds(300))
                .withExecutorKind(PipelineTargetKind.GITHUB_ACTIONS)
                .withInfraRetryCount(1);
        when(writer.markTimedOutFromRunning(job)).thenReturn(true);

        switched.process(job);

        verify(pipeline).cancel(42L, TARGET);
        verify(jenkins, never()).cancel(anyLong(), org.mockito.ArgumentMatchers.any());
    }

    @Test
    @DisplayName("No adapter for the destination kind: does not throw and the transition stays")
    void missingPipelineForTheKindDoesNotThrow() {
        when(targets.findByJobId(42L)).thenReturn(java.util.Optional.of(JENKINS_TARGET));
        final GradingJob job = GradingJob.running(42L, EXECUTION_ID, NOW.minusSeconds(300))
                .withExecutorKind(PipelineTargetKind.JENKINS)
                .withInfraRetryCount(1);
        when(writer.markTimedOutFromRunning(job)).thenReturn(true);

        step.process(job);

        assertEquals(GradingJobState.TIMED_OUT, job.getState());
        verify(pipeline, never()).cancel(anyLong(), org.mockito.ArgumentMatchers.any());
    }

    @Test
    @DisplayName("First running timeout (infraRetryCount == 0): requeues to PENDING and cancels the original run")
    void retriesOnceToPendingAndCancelsTheOriginalRun() {
        final GradingJob job = GradingJob.running(42L, EXECUTION_ID, NOW.minusSeconds(300))
                .withExecutorKind(PipelineTargetKind.GITHUB_ACTIONS);
        when(writer.markRetriedFromRunning(job)).thenReturn(true);

        step.process(job);

        assertEquals(GradingJobState.PENDING, job.getState());
        assertEquals(1, job.getInfraRetryCount());
        assertNull(job.getFailureCause());
        assertNull(job.getCompletedAt());
        verify(writer).markRetriedFromRunning(job);
        verify(writer, never()).markTimedOutFromRunning(job);
        verify(pipeline).cancel(42L, TARGET);
    }

    @Test
    @DisplayName("First running timeout cancels the target captured BEFORE the retry write")
    void cancelsTheTargetCapturedBeforeTheRetryWrite() {
        when(targets.findByJobId(42L)).thenReturn(Optional.of(TARGET)).thenReturn(Optional.of(JENKINS_TARGET));
        final GradingJob job = GradingJob.running(42L, EXECUTION_ID, NOW.minusSeconds(300));
        when(writer.markRetriedFromRunning(job)).thenReturn(true);

        step.process(job);

        verify(pipeline).cancel(42L, TARGET);
    }

    @Test
    @DisplayName("Lost retry race (result arrived first): no cancel and no TIMED_OUT write")
    void losingTheRetryRaceNeverCancelsNorTimesOut() {
        final GradingJob job = GradingJob.running(42L, EXECUTION_ID, NOW.minusSeconds(300));
        when(writer.markRetriedFromRunning(job)).thenReturn(false);

        step.process(job);

        verify(writer).markRetriedFromRunning(job);
        verify(writer, never()).markTimedOutFromRunning(job);
        verify(pipeline, never()).cancel(anyLong(), org.mockito.ArgumentMatchers.any());
    }

    @Test
    @DisplayName("Cancel failure on first-timeout retry does not undo the requeue nor throw")
    void aCancelFailureDuringRetryStillKeepsJobPending() {
        final GradingJob job = GradingJob.running(42L, EXECUTION_ID, NOW.minusSeconds(300));
        when(writer.markRetriedFromRunning(job)).thenReturn(true);
        doThrow(new RuntimeException("Runner unavailable")).when(pipeline).cancel(42L, TARGET);

        step.process(job);

        assertEquals(GradingJobState.PENDING, job.getState());
        assertEquals(1, job.getInfraRetryCount());
        verify(writer).markRetriedFromRunning(job);
        verify(writer, never()).markTimedOutFromRunning(job);
    }

    @Test
    @DisplayName("First running timeout runs the cancellation captured BEFORE the retry write, after it is won")
    void runsTheCancellationCapturedBeforeTheRetryWrite() {
        final Runnable captured = mock(Runnable.class);
        doReturn(captured).when(pipeline).captureRun(42L, TARGET);
        final GradingJob job = GradingJob.running(42L, EXECUTION_ID, NOW.minusSeconds(300));
        when(writer.markRetriedFromRunning(job)).thenReturn(true);

        step.process(job);

        final org.mockito.InOrder order = org.mockito.Mockito.inOrder(pipeline, writer, captured);
        order.verify(pipeline).captureRun(42L, TARGET);
        order.verify(writer).markRetriedFromRunning(job);
        order.verify(captured).run();
        verify(pipeline, never()).cancel(anyLong(), org.mockito.ArgumentMatchers.any());
    }

    @Test
    @DisplayName("Lost retry race: the captured cancellation is never run")
    void losingTheRetryRaceNeverRunsTheCapturedCancellation() {
        final Runnable captured = mock(Runnable.class);
        doReturn(captured).when(pipeline).captureRun(42L, TARGET);
        final GradingJob job = GradingJob.running(42L, EXECUTION_ID, NOW.minusSeconds(300));
        when(writer.markRetriedFromRunning(job)).thenReturn(false);

        step.process(job);

        verify(captured, never()).run();
    }

    @Test
    @DisplayName("A failing capture on first timeout still requeues the job and does not throw")
    void aFailingCaptureStillRequeuesTheJob() {
        doThrow(new IllegalStateException("jdbc down")).when(pipeline).captureRun(42L, TARGET);
        final GradingJob job = GradingJob.running(42L, EXECUTION_ID, NOW.minusSeconds(300));
        when(writer.markRetriedFromRunning(job)).thenReturn(true);

        org.junit.jupiter.api.Assertions.assertDoesNotThrow(() -> step.process(job));

        assertEquals(GradingJobState.PENDING, job.getState());
        verify(writer).markRetriedFromRunning(job);
        verify(pipeline, never()).cancel(anyLong(), org.mockito.ArgumentMatchers.any());
    }

    @Test
    @DisplayName("A failing destination lookup on first timeout still requeues the job and does not throw")
    void aFailingTargetLookupStillRequeuesTheJob() {
        when(targets.findByJobId(42L)).thenThrow(new IllegalStateException("jdbc down"));
        final GradingJob job = GradingJob.running(42L, EXECUTION_ID, NOW.minusSeconds(300));
        when(writer.markRetriedFromRunning(job)).thenReturn(true);

        org.junit.jupiter.api.Assertions.assertDoesNotThrow(() -> step.process(job));

        assertEquals(GradingJobState.PENDING, job.getState());
        verify(writer).markRetriedFromRunning(job);
    }
}
