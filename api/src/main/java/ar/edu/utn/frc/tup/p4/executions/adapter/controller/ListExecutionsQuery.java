package ar.edu.utn.frc.tup.p4.executions.adapter.controller;

import ar.edu.utn.frc.tup.p4.executions.domain.GradingJobPage;
import ar.edu.utn.frc.tup.p4.executions.domain.port.GradingJobLookup;
import ar.edu.utn.frc.tup.p4.authz.OrganizationContext;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.annotation.Isolation;

/** Read use case for the normal executions belonging to one attempt (issue #401). */
@Service
public class ListExecutionsQuery {

    /** Domain port; keeps persistence types out of the HTTP contract. */
    private final GradingJobLookup lookup;

    /** Resolves the organization that owns the requested attempt. */
    private final OrganizationContext organizationContext;

    /** Creates the query with organization context.
     * @param jobLookup domain read port
     * @param orgContext organization context resolver
     */
    @org.springframework.beans.factory.annotation.Autowired
    public ListExecutionsQuery(final GradingJobLookup jobLookup, final OrganizationContext orgContext) {
        this.lookup = jobLookup;
        this.organizationContext = orgContext;
    }

    /**
     * @param attemptId validated attempt identifier
     * @param page validated zero-based page
     * @param size validated page size
     * @return ordered page using snake_case metadata and public summaries
     */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public ExecutionPageResponse byAttempt(final String attemptId, final int page, final int size) {
        final GradingJobPage result = lookup.findByAttemptId(attemptId, page, size,
                organizationContext.currentOrganizationId());
        final long total = result.totalElements();
        final long pages = total / size + (total % size == 0 ? 0 : 1);
        return new ExecutionPageResponse(result.items().stream().map(ExecutionSummaryResponse::from).toList(),
                page, size, total, pages);
    }
}
