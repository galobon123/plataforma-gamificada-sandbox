package ar.edu.utn.frc.tup.p4.executions.adapter.controller;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

/**
 * Paginated response for one attempt. Empty and out-of-range pages are successful reads.
 * @param items ordered execution summaries
 * @param page requested zero-based page
 * @param size requested bounded size
 * @param totalElements matching normal jobs
 * @param totalPages ceiling of totalElements divided by size, zero for an empty attempt
 */
public record ExecutionPageResponse(List<ExecutionSummaryResponse> items, int page, int size,
                                    @JsonProperty("total_elements") long totalElements,
                                    @JsonProperty("total_pages") long totalPages) {
}
