package ar.edu.utn.frc.tup.p4.executions.domain;

import java.util.List;

/**
 * Framework-independent page of the teacher list.
 * @param items rows in persisted order
 * @param totalElements number of normal jobs matching the filters, before pagination
 */
public record TeacherExecutionPage(List<TeacherExecutionSummary> items, long totalElements) {
    /**
     * Protects the page from subsequent mutation by a persistence adapter.
     * @param items ordered rows
     * @param totalElements total matching normal jobs
     */
    public TeacherExecutionPage {
        items = List.copyOf(items);
    }
}
