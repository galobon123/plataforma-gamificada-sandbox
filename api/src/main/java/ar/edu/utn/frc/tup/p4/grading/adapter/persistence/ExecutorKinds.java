package ar.edu.utn.frc.tup.p4.grading.adapter.persistence;

import ar.edu.utn.frc.tup.p4.grading.domain.target.PipelineTargetKind;

/**
 * Maps the {@code grading_job.executor_kind} column back to the domain enum.
 */
final class ExecutorKinds {

    private ExecutorKinds() {
    }

    /**
     * @param value stored column value, possibly {@code null} or unknown
     * @return matching kind, or {@code null} for legacy and unknown rows
     */
    static PipelineTargetKind parse(final String value) {
        if (value == null) {
            return null;
        }
        for (final PipelineTargetKind kind : PipelineTargetKind.values()) {
            if (kind.name().equals(value)) {
                return kind;
            }
        }
        return null;
    }
}
