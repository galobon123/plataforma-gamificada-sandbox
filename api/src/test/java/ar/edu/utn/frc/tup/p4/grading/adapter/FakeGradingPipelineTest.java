package ar.edu.utn.frc.tup.p4.grading.adapter;

import ar.edu.utn.frc.tup.p4.grading.domain.DispatchReceipt;
import ar.edu.utn.frc.tup.p4.grading.domain.GradingJob;
import ar.edu.utn.frc.tup.p4.grading.domain.port.PermanentDispatchException;
import ar.edu.utn.frc.tup.p4.grading.domain.port.TransientDispatchException;
import ar.edu.utn.frc.tup.p4.grading.domain.target.PipelineTarget;
import ar.edu.utn.frc.tup.p4.grading.domain.target.PipelineTargetKind;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** Behavior of the fake CI used to test the coordinator. */
class FakeGradingPipelineTest {

    /** Any execution id; the fake never reads it. */
    private static final UUID EXECUTION_ID = UUID.fromString("11111111-2222-3333-4444-555555555555");

    private static final PipelineTarget TARGET = new PipelineTarget(1L, "default", PipelineTargetKind.GITHUB_ACTIONS,
            "org/tests", "workflow.yml", "main", null, "env:GITHUB_TOKEN", null, null, true, true, null, null, "test");

    private final FakeGradingPipeline pipeline = new FakeGradingPipeline();

    private static GradingJob job(final long id) {
        return GradingJob.pending(id, EXECUTION_ID);
    }

    @Test
    void successReturnsAReceiptAndLaunchesOneRun() {
        final DispatchReceipt receipt = pipeline.dispatch(job(1L), TARGET);

        assertNotNull(receipt.workflowRunId());
        assertEquals(1, pipeline.runsLaunched());
    }

    @Test
    void dispatchingTheSameJobTwiceLaunchesOneRun() {
        final DispatchReceipt first = pipeline.dispatch(job(1L), TARGET);
        final DispatchReceipt second = pipeline.dispatch(job(1L), TARGET);

        assertEquals(first, second);
        assertEquals(1, pipeline.runsLaunched());
    }

    @Test
    void differentJobsLaunchDifferentRuns() {
        pipeline.dispatch(job(1L), TARGET);
        pipeline.dispatch(job(2L), TARGET);

        assertEquals(2, pipeline.runsLaunched());
    }

    @Test
    void transientModeFailsWithoutLaunchingAndTheRetryLaunchesOne() {
        pipeline.setMode(FakeGradingPipeline.Mode.TRANSIENT_FAILURE);

        assertThrows(TransientDispatchException.class,
                () -> pipeline.dispatch(job(1L), TARGET));
        assertEquals(0, pipeline.runsLaunched());

        pipeline.setMode(FakeGradingPipeline.Mode.SUCCESS);
        pipeline.dispatch(job(1L), TARGET);
        assertEquals(1, pipeline.runsLaunched());
    }

    @Test
    void permanentModeFailsWithoutLaunching() {
        pipeline.setMode(FakeGradingPipeline.Mode.PERMANENT_FAILURE);

        assertThrows(PermanentDispatchException.class,
                () -> pipeline.dispatch(job(1L), TARGET));
        assertEquals(0, pipeline.runsLaunched());
    }

    @Test
    void cancelRecordsTheDestinationIdsInOrderAndNeverThrows() {
        final PipelineTarget otherTarget = new PipelineTarget(2L, "other",
                PipelineTargetKind.GITHUB_ACTIONS, "org/tests", "workflow.yml", "main", null,
                "env:GITHUB_TOKEN", null, null, true, true, null, null, "test");

        pipeline.cancel(999L, TARGET);
        pipeline.setMode(FakeGradingPipeline.Mode.TRANSIENT_FAILURE);
        pipeline.cancel(2L, otherTarget);
        pipeline.setMode(FakeGradingPipeline.Mode.PERMANENT_FAILURE);
        pipeline.cancel(999L, TARGET);

        assertEquals(List.of(1L, 2L, 1L), pipeline.cancelledTargets());
    }

    @Test
    void dispatchRecordsTheDestinationIdOfEachRun() {
        pipeline.dispatch(job(1L), TARGET);

        assertEquals(List.of(1L), pipeline.dispatchedTargets());
    }

    @Test
    void kindDefaultsToGithubActionsAndCanBeConfigured() {
        assertEquals(PipelineTargetKind.GITHUB_ACTIONS, pipeline.kind());
        assertEquals(PipelineTargetKind.JENKINS,
                new FakeGradingPipeline(PipelineTargetKind.JENKINS).kind());
    }
}
