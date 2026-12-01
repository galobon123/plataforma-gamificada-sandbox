package ar.edu.utn.frc.tup.p4.executions.adapter.controller;

import ar.edu.utn.frc.tup.p4.authz.OrganizationContext;
import ar.edu.utn.frc.tup.p4.executions.domain.ExecutionSearchCriteria;
import ar.edu.utn.frc.tup.p4.executions.domain.TeacherExecutionPage;
import ar.edu.utn.frc.tup.p4.executions.domain.port.ExecutionSearch;
import ar.edu.utn.frc.tup.p4.shared.errors.ApiException;
import ar.edu.utn.frc.tup.p4.shared.errors.ErrorCode;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/** Read use case for the teacher list of executions of one challenge (issue #575). */
@Service
public class ListTeacherExecutionsQuery {

    /** Domain port; keeps persistence types out of the HTTP contract. */
    private final ExecutionSearch executionSearch;

    /** Resolves the caller's organization before listing. */
    private final OrganizationContext organizationContext;

    /**
     * @param search domain read port
     * @param orgContext organization context resolver
     */
    public ListTeacherExecutionsQuery(final ExecutionSearch search, final OrganizationContext orgContext) {
        this.executionSearch = search;
        this.organizationContext = orgContext;
    }

    /**
     * @param criteria validated filters
     * @param page validated zero-based page
     * @param size validated page size
     * @return ordered page using snake_case metadata
     */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public TeacherExecutionPageResponse search(final ExecutionSearchCriteria criteria, final int page,
                                               final int size) {
        if (criteria.from() != null && criteria.to() != null && criteria.from().isAfter(criteria.to())) {
            throw new ApiException(HttpStatus.BAD_REQUEST, ErrorCode.VALIDATION_ERROR,
                    "from must not be after to");
        }
        final TeacherExecutionPage result = executionSearch.search(criteria, page, size,
                organizationContext.currentOrganizationId());
        final long total = result.totalElements();
        final long pages = total / size + (total % size == 0 ? 0 : 1);
        return new TeacherExecutionPageResponse(
                result.items().stream().map(TeacherExecutionResponse::from).toList(), page, size, total, pages);
    }
}
