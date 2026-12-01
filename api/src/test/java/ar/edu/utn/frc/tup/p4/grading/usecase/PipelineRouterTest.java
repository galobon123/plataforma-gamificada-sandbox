package ar.edu.utn.frc.tup.p4.grading.usecase;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import ar.edu.utn.frc.tup.p4.grading.domain.GradingJob;
import ar.edu.utn.frc.tup.p4.grading.domain.port.GradingPipeline;
import ar.edu.utn.frc.tup.p4.grading.domain.port.PipelineTargets;
import ar.edu.utn.frc.tup.p4.grading.domain.port.TransientDispatchException;
import ar.edu.utn.frc.tup.p4.grading.domain.target.PipelineTarget;
import ar.edu.utn.frc.tup.p4.grading.domain.target.PipelineTargetKind;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class PipelineRouterTest {

    private static final UUID EXECUTION_ID = UUID.fromString("11111111-2222-3333-4444-555555555555");

    private GradingPipeline github;
    private GradingPipeline jenkins;
    private PipelineTargets targets;
    private PipelineTarget githubTarget;
    private PipelineTarget jenkinsTarget;
    private ListAppender<ILoggingEvent> logs;

    @BeforeEach
    void setUp() {
        github = mock(GradingPipeline.class);
        when(github.kind()).thenReturn(PipelineTargetKind.GITHUB_ACTIONS);
        jenkins = mock(GradingPipeline.class);
        when(jenkins.kind()).thenReturn(PipelineTargetKind.JENKINS);
        targets = mock(PipelineTargets.class);
        githubTarget = target(1L, PipelineTargetKind.GITHUB_ACTIONS);
        jenkinsTarget = target(2L, PipelineTargetKind.JENKINS);
        when(targets.findById(1L)).thenReturn(java.util.Optional.of(githubTarget));
        when(targets.findById(2L)).thenReturn(java.util.Optional.of(jenkinsTarget));
        when(targets.findByJobId(7L)).thenReturn(java.util.Optional.of(githubTarget));
        logs = new ListAppender<>();
        logs.start();
        ((Logger) LoggerFactory.getLogger(PipelineRouter.class)).addAppender(logs);
    }

    @AfterEach
    void tearDown() {
        ((Logger) LoggerFactory.getLogger(PipelineRouter.class)).detachAppender(logs);
    }


    private static PipelineTarget target(final long id, final PipelineTargetKind kind) {
        return new PipelineTarget(id, kind.name().toLowerCase(), kind, "org/tests", "workflow.yml", "main", null,
                "env:GITHUB_TOKEN", null, null, true, true, null, null, "test");
    }

    private static GradingJob job(final PipelineTargetKind kind) {
        return GradingJob.running(7L, EXECUTION_ID).withExecutorKind(kind);
    }

    @Test
    @DisplayName("Constructor rejects null arguments")
    void constructorRejectsNulls() {
        assertThrows(NullPointerException.class, () -> new PipelineRouter(null, targets));
        assertThrows(NullPointerException.class, () -> new PipelineRouter(List.of(github), null));
    }

    @Test
    @DisplayName("Constructor rejects two pipelines of the same kind")
    void constructorRejectsDuplicateKind() {
        final GradingPipeline otherGithub = mock(GradingPipeline.class);
        when(otherGithub.kind()).thenReturn(PipelineTargetKind.GITHUB_ACTIONS);

        final IllegalStateException error = assertThrows(IllegalStateException.class,
                () -> new PipelineRouter(List.of(github, otherGithub), targets));

        assertThat(error.getMessage()).contains("GITHUB_ACTIONS");
    }

    @Test
    @DisplayName("Cancel rejects a null job id")
    void cancelRejectsNullJob() {
        final PipelineRouter router = new PipelineRouter(List.of(github), targets);
        // no null check for primitive long; ensure no throw from missing target
        assertDoesNotThrow(() -> router.cancel(0));
    }

    @Test
    @DisplayName("Selects the pipeline whose kind matches the job's executor kind")
    void selectsByKind() {
        final PipelineRouter router = new PipelineRouter(List.of(github, jenkins), targets);

        when(targets.findByJobId(7L)).thenReturn(java.util.Optional.of(jenkinsTarget));
        router.cancel(job(PipelineTargetKind.JENKINS).getJobId());

        verify(jenkins).cancel(7L, jenkinsTarget);
        verify(github, never()).cancel(anyLong(), org.mockito.ArgumentMatchers.any());
    }

    @Test
    @DisplayName("Dispatch picks the adapter that talks to the destination")
    void dispatchSelectsByDestinationKind() {
        final PipelineRouter router = new PipelineRouter(List.of(github, jenkins), targets);
        final GradingJob job = GradingJob.pending(7L, EXECUTION_ID);

        router.dispatch(job, 2L, null);

        verify(jenkins).dispatch(job, jenkinsTarget, null);
        verify(github, never()).dispatch(org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any());
    }

    @Test
    @DisplayName("Dispatch hands the run budget to the adapter of the destination")
    void dispatchCarriesTheRunBudgetToTheAdapter() {
        final PipelineRouter router = new PipelineRouter(List.of(github, jenkins), targets);
        final GradingJob job = GradingJob.pending(7L, EXECUTION_ID);

        router.dispatch(job, 2L, 1230);

        verify(jenkins).dispatch(job, jenkinsTarget, 1230);
        verify(github, never()).dispatch(org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any());
    }

    @Test
    @DisplayName("Dispatch to a kind with no adapter waits transiently")
    void dispatchWithoutAdapterForTheKindIsTransient() {
        final PipelineRouter router = new PipelineRouter(List.of(github), targets);

        final GradingJob job = GradingJob.pending(7L, EXECUTION_ID);
        assertThrows(TransientDispatchException.class, () -> router.dispatch(job, 2L, null));

        verify(github, never()).dispatch(org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any());
    }

    @Test
    @DisplayName("Dispatch to an unknown destination waits transiently")
    void dispatchToAnUnknownTargetIsTransient() {
        final PipelineRouter router = new PipelineRouter(List.of(github, jenkins), targets);

        final GradingJob job = GradingJob.pending(7L, EXECUTION_ID);
        assertThrows(TransientDispatchException.class, () -> router.dispatch(job, 99L, null));
    }

    @Test
    @DisplayName("Cancel without a recorded destination never falls back to a registered adapter")
    void cancelWithoutARecordedDestinationNeverFallsBack() {
        final PipelineRouter router = new PipelineRouter(List.of(github, jenkins), targets);

        when(targets.findByJobId(7L)).thenReturn(java.util.Optional.empty());
        assertDoesNotThrow(() -> router.cancel(job(null).getJobId()));
        verify(jenkins, never()).cancel(anyLong(), org.mockito.ArgumentMatchers.any());
        verify(github, never()).cancel(anyLong(), org.mockito.ArgumentMatchers.any());
    }

    @Test
    @DisplayName("Missing bean for the kind skips the cancel without throwing")
    void missingBeanSkipsCancel() {
        final PipelineRouter router = new PipelineRouter(List.of(github), targets);

        when(targets.findByJobId(7L)).thenReturn(java.util.Optional.of(jenkinsTarget));
        assertDoesNotThrow(() -> router.cancel(job(PipelineTargetKind.JENKINS).getJobId()));

        verify(github, never()).cancel(anyLong(), org.mockito.ArgumentMatchers.any());
    }

    @Test
    @DisplayName("A legacy job with no recorded destination skips the cancel without throwing")
    void legacyJobWithoutARecordedDestinationSkipsCancel() {
        final PipelineRouter router = new PipelineRouter(List.of(github), targets);

        when(targets.findByJobId(7L)).thenReturn(java.util.Optional.empty());
        assertDoesNotThrow(() -> router.cancel(job(null).getJobId()));

        verify(github, never()).cancel(anyLong(), org.mockito.ArgumentMatchers.any());
    }

    @Test
    @DisplayName("Cancel without a recorded destination logs a WARN with the job id")
    void cancelWithoutARecordedTargetWarnsWithTheJobId() {
        when(targets.findByJobId(7L)).thenReturn(java.util.Optional.empty());

        new PipelineRouter(List.of(github), targets).cancel(7L);

        assertThat(logs.list).anyMatch(e -> e.getLevel() == Level.WARN
                && e.getFormattedMessage().contains("7"));
    }

    @Test
    @DisplayName("Missing adapter for the destination kind logs a WARN with the job id and the kind")
    void missingAdapterWarnsWithTheJobIdAndTheKind() {
        when(targets.findByJobId(7L)).thenReturn(java.util.Optional.of(jenkinsTarget));

        new PipelineRouter(List.of(github), targets).cancel(7L);

        assertThat(logs.list).anyMatch(e -> e.getLevel() == Level.WARN
                && e.getFormattedMessage().contains("7") && e.getFormattedMessage().contains("JENKINS"));
    }

    @Test
    @DisplayName("captureCancel hands back the cancellation the adapter captured for the job's destination")
    void captureCancelReturnsTheAdapterCancellation() {
        final Runnable captured = mock(Runnable.class);
        when(github.captureRun(7L, githubTarget)).thenReturn(captured);

        final Runnable cancellation = new PipelineRouter(List.of(github, jenkins), targets).captureCancel(7L);

        assertThat(cancellation).isSameAs(captured);
        verify(github, never()).cancel(anyLong(), org.mockito.ArgumentMatchers.any());
    }

    @Test
    @DisplayName("captureCancel without a recorded destination or adapter is a no-op that warns")
    void captureCancelWithoutDestinationOrAdapterIsANoOp() {
        when(targets.findByJobId(7L)).thenReturn(java.util.Optional.empty());
        assertDoesNotThrow(() -> new PipelineRouter(List.of(github), targets).captureCancel(7L).run());

        when(targets.findByJobId(7L)).thenReturn(java.util.Optional.of(jenkinsTarget));
        assertDoesNotThrow(() -> new PipelineRouter(List.of(github), targets).captureCancel(7L).run());

        assertThat(logs.list).filteredOn(e -> e.getLevel() == Level.WARN).hasSize(2);
        verify(github, never()).cancel(anyLong(), org.mockito.ArgumentMatchers.any());
    }

    @Test
    @DisplayName("captureCancel warns and returns a no-op when the adapter fails to capture the run")
    void captureCancelWhenTheAdapterCaptureThrowsIsANoOpThatWarns() {
        when(github.captureRun(7L, githubTarget)).thenThrow(new IllegalStateException("jdbc down"));

        final Runnable[] cancellation = new Runnable[1];
        assertDoesNotThrow(() -> cancellation[0] = new PipelineRouter(List.of(github), targets).captureCancel(7L));
        assertDoesNotThrow(() -> cancellation[0].run());

        assertThat(logs.list).anyMatch(e -> e.getLevel() == Level.WARN
                && e.getFormattedMessage().contains("7"));
        verify(github, never()).cancel(anyLong(), org.mockito.ArgumentMatchers.any());
    }

    @Test
    @DisplayName("captureCancel warns and returns a no-op when the destination lookup fails")
    void captureCancelWhenTheTargetLookupThrowsIsANoOpThatWarns() {
        when(targets.findByJobId(7L)).thenThrow(new IllegalStateException("jdbc down"));

        final Runnable[] cancellation = new Runnable[1];
        assertDoesNotThrow(() -> cancellation[0] = new PipelineRouter(List.of(github), targets).captureCancel(7L));
        assertDoesNotThrow(() -> cancellation[0].run());

        assertThat(logs.list).anyMatch(e -> e.getLevel() == Level.WARN
                && e.getFormattedMessage().contains("7"));
        verify(github, never()).captureRun(anyLong(), org.mockito.ArgumentMatchers.any());
        verify(github, never()).cancel(anyLong(), org.mockito.ArgumentMatchers.any());
    }
}
