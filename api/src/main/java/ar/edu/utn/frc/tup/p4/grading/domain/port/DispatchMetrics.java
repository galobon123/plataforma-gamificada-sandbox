package ar.edu.utn.frc.tup.p4.grading.domain.port;

import ar.edu.utn.frc.tup.p4.grading.domain.target.PipelineTargetKind;

/**
 * Output port for dispatch observability metrics (Issue #558).
 */
public interface DispatchMetrics {

    /**
     * Records a dispatch attempt with target kind and outcome.
     *
     * @param kind the pipeline target kind
     * @param outcome the dispatch outcome (e.g. "ok", "transient", "permanent")
     */
    void recordAttempt(PipelineTargetKind kind, String outcome);

    /**
     * Records that dispatch retries were exhausted for a target kind.
     *
     * @param kind the pipeline target kind
     */
    default void recordExhausted(PipelineTargetKind kind) {
        // Default no-op for backward compatibility
    }

    /**
     * Records a redispatch from one CI kind to another (HU-5.6-T8).
     *
     * @param from original CI target kind
     * @param to destination CI target kind
     */
    default void recordRedispatch(PipelineTargetKind from, PipelineTargetKind to) {
        // Default no-op for backward compatibility
    }
}
