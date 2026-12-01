package ar.edu.utn.frc.tup.p4.grading.domain.port;

import ar.edu.utn.frc.tup.p4.grading.domain.DispatchReceipt;
import ar.edu.utn.frc.tup.p4.grading.domain.GradingJob;
import ar.edu.utn.frc.tup.p4.grading.domain.target.PipelineTarget;
import ar.edu.utn.frc.tup.p4.grading.domain.target.PipelineTargetKind;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Pins the three signatures of the port; behavior is covered by the adapters. */
class GradingPipelineShapeTest {

    /** Any execution id; the stub never reads it. */
    private static final UUID EXECUTION_ID = UUID.fromString("11111111-2222-3333-4444-555555555555");

    private final GradingPipeline pipeline = new StubPipeline();

    private static final PipelineTarget TARGET = new PipelineTarget(
            1L,
            "default",
            PipelineTargetKind.GITHUB_ACTIONS,
            "org/tests",
            "workflow.yml",
            "main",
            null,
            "env:GITHUB_TOKEN",
            null,
            null,
            true,
            true,
            null,
            null,
            "test"
    );

    @Test
    void dispatchTakesAJobAndReturnsAReceipt() {
        final GradingJob job = GradingJob.pending(1L, EXECUTION_ID);

        assertEquals("run-1", pipeline.dispatch(job, TARGET).workflowRunId());
    }

    @Test
    void cancelTakesAJobIdAndReturnsNothing() {
        pipeline.cancel(1L, TARGET);
    }

    @Test
    void kindReportsTheExecutorKind() {
        assertEquals(PipelineTargetKind.JENKINS, pipeline.kind());
    }

    private static final class StubPipeline implements GradingPipeline {

        @Override
        public DispatchReceipt dispatch(final GradingJob job, final PipelineTarget target) {
            return new DispatchReceipt("run-" + job.getJobId());
        }

        @Override
        public void cancel(final long jobId, final PipelineTarget target) {
            // nothing to cancel in the stub
        }

        @Override
        public PipelineTargetKind kind() {
            return PipelineTargetKind.JENKINS;
        }
    }
}
