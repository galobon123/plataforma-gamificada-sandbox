package ar.edu.utn.frc.tup.p4.executions.domain.port;

import ar.edu.utn.frc.tup.p4.executions.domain.RegradeOutcome;

import java.util.UUID;

/**
 * Queues a new run of an execution that ended in INTERNAL_ERROR (issue #555). The attempt, the
 * source sha and the tests stay as they were: only the run is new. Joins the caller's transaction.
 */
public interface ExecutionRegrader {

    /**
     * Sends the job back to PENDING and the execution back to QUEUED, in one step, only when the
     * execution is in INTERNAL_ERROR. Two concurrent calls cannot both win.
     *
     * @param executionId public execution to re-run
     * @return REGRADED, NOT_FOUND for an unknown id or a dry-run, NOT_REGRADABLE for any other status
     */
    RegradeOutcome regrade(UUID executionId);
}
