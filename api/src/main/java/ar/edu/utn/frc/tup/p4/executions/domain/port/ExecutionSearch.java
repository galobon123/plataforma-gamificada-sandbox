package ar.edu.utn.frc.tup.p4.executions.domain.port;

import ar.edu.utn.frc.tup.p4.executions.domain.ExecutionSearchCriteria;
import ar.edu.utn.frc.tup.p4.executions.domain.TeacherExecutionPage;
import java.util.UUID;

/**
 * Filtered search over the normal executions of a challenge, for teachers.
 */
public interface ExecutionSearch {

    /**
     * Lists normal jobs (never dry-runs) of one challenge, newest first, breaking timestamp ties by job id.
     * @param criteria filters; the challenge scope is always set
     * @param page zero-based page, validated by the caller
     * @param size requested size, validated by the caller
     * @param organizationId organization whose jobs are listed
     * @return the rows of the page and the total matching the filters
     */
    TeacherExecutionPage search(ExecutionSearchCriteria criteria, int page, int size, UUID organizationId);
}
