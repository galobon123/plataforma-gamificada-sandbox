package ar.edu.utn.frc.tup.p4.executions.adapter.controller;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

/**
 * Paginated response of the teacher list. Empty and out-of-range pages are successful reads.
 * @param items ordered rows
 * @param page requested zero-based page
 * @param size requested bounded size
 * @param totalElements normal jobs matching the filters
 * @param totalPages ceiling of totalElements divided by size, zero when nothing matches
 */
public record TeacherExecutionPageResponse(List<TeacherExecutionResponse> items, int page, int size,
                                           @JsonProperty("total_elements") long totalElements,
                                           @JsonProperty("total_pages") long totalPages) {
}
