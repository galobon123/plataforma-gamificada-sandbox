package ar.edu.utn.frc.tup.p4.grading.usecase;

import ar.edu.utn.frc.tup.p4.grading.domain.port.DispatchMetrics;
import ar.edu.utn.frc.tup.p4.grading.domain.port.DownloadFailures;
import ar.edu.utn.frc.tup.p4.grading.domain.port.GradingJobWriter;
import java.util.Objects;

/**
 * Where the outcome of a PENDING job goes (issues #461, #558).
 *
 * @param writer persists the outcome
 * @param downloadFailures counts the jobs failed by a download
 * @param dispatchMetrics records metrics for dispatches
 */
public record JobOutcomePorts(GradingJobWriter writer, DownloadFailures downloadFailures,
                              DispatchMetrics dispatchMetrics) {

    /** Rejects a missing port. */
    public JobOutcomePorts {
        Objects.requireNonNull(writer, "writer");
        Objects.requireNonNull(downloadFailures, "downloadFailures");
        Objects.requireNonNull(dispatchMetrics, "dispatchMetrics");
    }

    /**
     * Backward-compatible constructor defaulting dispatchMetrics to a no-op implementation.
     *
     * @param jobWriter persists the outcome
     * @param downloadFailureTracker counts the jobs failed by a download
     */
    public JobOutcomePorts(final GradingJobWriter jobWriter, final DownloadFailures downloadFailureTracker) {
        this(jobWriter, downloadFailureTracker, (kind, outcome) -> { });
    }

}
