package ar.edu.utn.frc.tup.p4.grading.usecase;

import ar.edu.utn.frc.tup.p4.executions.domain.GradingJobState;
import ar.edu.utn.frc.tup.p4.grading.domain.GradingJob;
import ar.edu.utn.frc.tup.p4.grading.domain.TargetOption;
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
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class JobTimeoutStepTest {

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
    private PipelineTargetResolver resolver;
    private Clock clock;
    private JobTimeoutStep step;

    @BeforeEach
    void setUp() {
        writer = mock(GradingJobWriter.class);
        pipeline = mock(GradingPipeline.class, org.mockito.Mockito.CALLS_REAL_METHODS);
        when(pipeline.kind()).thenReturn(PipelineTargetKind.GITHUB_ACTIONS);
        targets = org.mockito.Mockito.mock(PipelineTargets.class);
        org.mockito.Mockito.when(targets.findByJobId(42L)).thenReturn(java.util.Optional.of(TARGET));
        router = new PipelineRouter(List.of(pipeline), targets);
        resolver = mock(PipelineTargetResolver.class);
        // By default there is no active target of the other kind: the old INFRA_FAILED path.
        when(resolver.resolveOtherKind(42L)).thenThrow(new NoPipelineTargetAvailableException("no other kind"));
        clock = Clock.fixed(NOW, ZoneOffset.UTC);
        step = new JobTimeoutStep(writer, router, resolver, clock);
    }

    @Test
    @DisplayName("Constructor rejects null arguments")
    void constructorRejectsNulls() {
        assertThrows(NullPointerException.class, () -> new JobTimeoutStep(null, router, resolver, clock));
        assertThrows(NullPointerException.class, () -> new JobTimeoutStep(writer, null, resolver, clock));
        assertThrows(NullPointerException.class, () -> new JobTimeoutStep(writer, router, null, clock));
        assertThrows(NullPointerException.class, () -> new JobTimeoutStep(writer, router, resolver, null));
    }

    @Test
    @DisplayName("Process rejects null job")
    void processRejectsNullJob() {
        assertThrows(NullPointerException.class, () -> step.process(null));
    }

    @Test
    @DisplayName("Winning write: job transitions to INFRA_FAILED and pipeline cancels")
    void processWinsWriteAndCancels() {
        final GradingJob job = GradingJob.dispatched(42L, EXECUTION_ID, NOW.minusSeconds(300));
        when(writer.markInfraFailedFromDispatched(job)).thenReturn(true);

        step.process(job);

        assertEquals(GradingJobState.INFRA_FAILED, job.getState());
        assertEquals(ar.edu.utn.frc.tup.p4.executions.domain.FailureCause.NOT_CLAIMED, job.getFailureCause());
        assertEquals(NOW, job.getCompletedAt());
        verify(writer).markInfraFailedFromDispatched(job);
        verify(pipeline).cancel(42L, TARGET);
    }

    @Test
    @DisplayName("Losing write race: does not cancel pipeline")
    void processLosesWriteRace() {
        final GradingJob job = GradingJob.dispatched(42L, EXECUTION_ID, NOW.minusSeconds(300));
        when(writer.markInfraFailedFromDispatched(job)).thenReturn(false);

        step.process(job);

        assertEquals(GradingJobState.INFRA_FAILED, job.getState());
        verify(writer).markInfraFailedFromDispatched(job);
        verify(pipeline, never()).cancel(anyLong(), org.mockito.ArgumentMatchers.any());
    }

    @Test
    @DisplayName("Pipeline cancel failure is isolated and does not throw")
    void pipelineCancelFailureDoesNotThrow() {
        final GradingJob job = GradingJob.dispatched(42L, EXECUTION_ID, NOW.minusSeconds(300));
        when(writer.markInfraFailedFromDispatched(job)).thenReturn(true);
        doThrow(new RuntimeException("Runner unavailable")).when(pipeline).cancel(42L, TARGET);

        step.process(job);

        verify(pipeline).cancel(42L, TARGET);
    }

    @Test
    @DisplayName("In-flight switch: cancels through the pipeline of the job's kind, not the configured one")
    void cancelsThroughThePipelineOfTheJobKind() {
        final GradingPipeline jenkins = mock(GradingPipeline.class, org.mockito.Mockito.CALLS_REAL_METHODS);
        when(jenkins.kind()).thenReturn(PipelineTargetKind.JENKINS);
        final JobTimeoutStep switched = new JobTimeoutStep(writer,
                new PipelineRouter(List.of(pipeline, jenkins), targets), resolver, clock);
        final GradingJob job = GradingJob.dispatched(42L, EXECUTION_ID, NOW.minusSeconds(300))
                .withExecutorKind(PipelineTargetKind.GITHUB_ACTIONS);
        when(writer.markInfraFailedFromDispatched(job)).thenReturn(true);

        switched.process(job);

        verify(pipeline).cancel(42L, TARGET);
        verify(jenkins, never()).cancel(anyLong(), org.mockito.ArgumentMatchers.any());
    }

    @Test
    @DisplayName("No adapter for the destination kind: does not throw and the transition stays")
    void missingPipelineForTheKindDoesNotThrow() {
        when(targets.findByJobId(42L)).thenReturn(java.util.Optional.of(JENKINS_TARGET));
        final GradingJob job = GradingJob.dispatched(42L, EXECUTION_ID, NOW.minusSeconds(300))
                .withExecutorKind(PipelineTargetKind.JENKINS);
        when(writer.markInfraFailedFromDispatched(job)).thenReturn(true);

        step.process(job);

        assertEquals(GradingJobState.INFRA_FAILED, job.getState());
        verify(pipeline, never()).cancel(anyLong(), org.mockito.ArgumentMatchers.any());
    }

    private void otherKindAvailable() {
        doReturn(new TargetOption(2L, "jenkins", PipelineTargetKind.JENKINS, false, true))
                .when(resolver).resolveOtherKind(42L);
    }

    @Test
    @DisplayName("Redispatch: a stale job with the switch unspent goes back to PENDING and the original run is cancelled")
    void redispatchesOnceAndCancelsTheOriginal() {
        otherKindAvailable();
        final GradingJob job = GradingJob.dispatched(42L, EXECUTION_ID, NOW.minusSeconds(300))
                .withExecutorKind(PipelineTargetKind.GITHUB_ACTIONS);
        when(writer.markRedispatchedFromDispatched(job)).thenReturn(true);

        step.process(job);

        assertEquals(GradingJobState.PENDING, job.getState());
        assertEquals(1, job.getRedispatchCount());
        verify(writer).markRedispatchedFromDispatched(job);
        verify(writer, never()).markInfraFailedFromDispatched(job);
        verify(pipeline).cancel(42L, TARGET);
    }

    @Test
    @DisplayName("Redispatch cancels the target read BEFORE the switch, not the one stored after it")
    void cancelsTheTargetCapturedBeforeTheSwitch() {
        otherKindAvailable();
        when(targets.findByJobId(42L)).thenReturn(Optional.of(TARGET)).thenReturn(Optional.of(JENKINS_TARGET));
        final GradingJob job = GradingJob.dispatched(42L, EXECUTION_ID, NOW.minusSeconds(300));
        when(writer.markRedispatchedFromDispatched(job)).thenReturn(true);

        step.process(job);

        verify(pipeline).cancel(42L, TARGET);
    }

    @Test
    @DisplayName("No active target of the other kind: INFRA_FAILED as before, nothing redispatched")
    void noOtherKindFailsTheJob() {
        final GradingJob job = GradingJob.dispatched(42L, EXECUTION_ID, NOW.minusSeconds(300));
        when(writer.markInfraFailedFromDispatched(job)).thenReturn(true);

        step.process(job);

        assertEquals(GradingJobState.INFRA_FAILED, job.getState());
        verify(writer, never()).markRedispatchedFromDispatched(job);
        verify(pipeline).cancel(42L, TARGET);
    }

    @Test
    @DisplayName("Already redispatched: INFRA_FAILED, no third attempt")
    void anAlreadyRedispatchedJobFails() {
        otherKindAvailable();
        final GradingJob job = GradingJob.dispatched(42L, EXECUTION_ID, NOW.minusSeconds(300))
                .withRedispatchCount(1);
        when(writer.markInfraFailedFromDispatched(job)).thenReturn(true);

        step.process(job);

        assertEquals(GradingJobState.INFRA_FAILED, job.getState());
        verify(writer, never()).markRedispatchedFromDispatched(job);
        verify(writer).markInfraFailedFromDispatched(job);
        verify(pipeline).cancel(42L, TARGET);
    }

    @Test
    @DisplayName("Lost race (claim won first): no cancel, and no INFRA_FAILED write either")
    void losingTheSwitchRaceNeverCancels() {
        otherKindAvailable();
        final GradingJob job = GradingJob.dispatched(42L, EXECUTION_ID, NOW.minusSeconds(300));
        when(writer.markRedispatchedFromDispatched(job)).thenReturn(false);

        step.process(job);

        verify(writer).markRedispatchedFromDispatched(job);
        verify(writer, never()).markInfraFailedFromDispatched(job);
        verify(pipeline, never()).cancel(anyLong(), org.mockito.ArgumentMatchers.any());
    }

    @Test
    @DisplayName("A cancel failure of the original run does not undo the switch nor throw")
    void aCancelFailureStillSwitches() {
        otherKindAvailable();
        final GradingJob job = GradingJob.dispatched(42L, EXECUTION_ID, NOW.minusSeconds(300));
        when(writer.markRedispatchedFromDispatched(job)).thenReturn(true);
        doThrow(new RuntimeException("Runner unavailable")).when(pipeline).cancel(42L, TARGET);

        step.process(job);

        assertEquals(GradingJobState.PENDING, job.getState());
        verify(writer).markRedispatchedFromDispatched(job);
        verify(writer, never()).markInfraFailedFromDispatched(job);
    }

    @Test
    @DisplayName("Redispatch runs the cancellation captured BEFORE the switch, after it is won")
    void runsTheCancellationCapturedBeforeTheSwitch() {
        otherKindAvailable();
        final Runnable captured = mock(Runnable.class);
        doReturn(captured).when(pipeline).captureRun(42L, TARGET);
        final GradingJob job = GradingJob.dispatched(42L, EXECUTION_ID, NOW.minusSeconds(300));
        when(writer.markRedispatchedFromDispatched(job)).thenReturn(true);

        step.process(job);

        final org.mockito.InOrder order = org.mockito.Mockito.inOrder(pipeline, writer, captured);
        order.verify(pipeline).captureRun(42L, TARGET);
        order.verify(writer).markRedispatchedFromDispatched(job);
        order.verify(captured).run();
        verify(pipeline, never()).cancel(anyLong(), org.mockito.ArgumentMatchers.any());
    }

    @Test
    @DisplayName("A failing capture on redispatch still switches the job and does not throw")
    void aFailingCaptureStillRedispatchesTheJob() {
        otherKindAvailable();
        doThrow(new IllegalStateException("jdbc down")).when(pipeline).captureRun(42L, TARGET);
        final GradingJob job = GradingJob.dispatched(42L, EXECUTION_ID, NOW.minusSeconds(300));
        when(writer.markRedispatchedFromDispatched(job)).thenReturn(true);

        org.junit.jupiter.api.Assertions.assertDoesNotThrow(() -> step.process(job));

        assertEquals(GradingJobState.PENDING, job.getState());
        verify(writer).markRedispatchedFromDispatched(job);
        verify(pipeline, never()).cancel(anyLong(), org.mockito.ArgumentMatchers.any());
    }

    @Test
    @DisplayName("A failing destination lookup on redispatch still switches the job and does not throw")
    void aFailingTargetLookupStillRedispatchesTheJob() {
        otherKindAvailable();
        when(targets.findByJobId(42L)).thenThrow(new IllegalStateException("jdbc down"));
        final GradingJob job = GradingJob.dispatched(42L, EXECUTION_ID, NOW.minusSeconds(300));
        when(writer.markRedispatchedFromDispatched(job)).thenReturn(true);

        org.junit.jupiter.api.Assertions.assertDoesNotThrow(() -> step.process(job));

        assertEquals(GradingJobState.PENDING, job.getState());
        verify(writer).markRedispatchedFromDispatched(job);
    }
}
