package ar.edu.utn.frc.tup.p4.executions.domain;

import java.util.List;

/**
 * Framework-independent page of execution summaries.
 * @param items summaries in persisted order
 * @param totalElements number of normal jobs matching the attempt, before pagination
 */
public record GradingJobPage(List<GradingJobSummary> items, long totalElements) {
    /**
     * Protects the page from subsequent mutation by a persistence adapter.
     * @param items ordered summaries
     * @param totalElements total matching normal jobs
     */
    public GradingJobPage {
        items = List.copyOf(items);
    }
}
