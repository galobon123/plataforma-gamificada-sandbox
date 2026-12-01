package ar.edu.utn.frc.tup.p4.executions.domain.port;

import ar.edu.utn.frc.tup.p4.executions.domain.GradingJobView;
import ar.edu.utn.frc.tup.p4.executions.domain.GradingJobPage;

import java.util.Optional;
import java.util.UUID;

/**
 * Consulta del job de corrección asociado a una ejecución.
 */
public interface GradingJobLookup {


    /** Finds a job only inside its organization.
     * @param executionId execution identifier
     * @param organizationId owning organization
     * @return job view when a matching job exists
     */
    Optional<GradingJobView> findByExecutionId(UUID executionId, UUID organizationId);


    /** Lists jobs inside the organization before paging or counting.
     * @param attemptId exact attempt identifier
     * @param page zero-based page
     * @param size requested page size
     * @param organizationId owning organization
     * @return requested page and total count
     */
    GradingJobPage findByAttemptId(String attemptId, int page, int size, UUID organizationId);
}
