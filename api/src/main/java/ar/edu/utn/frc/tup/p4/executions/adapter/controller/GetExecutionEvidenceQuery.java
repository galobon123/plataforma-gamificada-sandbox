package ar.edu.utn.frc.tup.p4.executions.adapter.controller;

import ar.edu.utn.frc.tup.p4.authz.OrganizationContext;
import ar.edu.utn.frc.tup.p4.executions.domain.GradingJobView;
import ar.edu.utn.frc.tup.p4.executions.domain.port.GradingJobLookup;
import ar.edu.utn.frc.tup.p4.shared.errors.ApiException;
import ar.edu.utn.frc.tup.p4.shared.errors.ErrorCode;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.util.Map;
import java.util.UUID;

/**
 * Reads the {@code evidence} the agent delivered and the job stored in {@code grading_job.result}
 * (issue #569). Only the teacher endpoint uses it: the student-facing GET never copies the evidence. The job is
 * read inside the caller's organization, so another organization's execution answers the same 404 as a missing one.
 */
@Service
public class GetExecutionEvidenceQuery {

    /** Jobs of the new path; dry-runs are never served by it. */
    private final GradingJobLookup gradingJobLookup;

    /** Resolves the caller's organization before reading the job. */
    private final OrganizationContext organizationContext;

    /**
     * @param jobLookup the lookup of the job linked to an execution
     * @param orgContext organization context resolver
     */
    public GetExecutionEvidenceQuery(final GradingJobLookup jobLookup, final OrganizationContext orgContext) {
        this.gradingJobLookup = jobLookup;
        this.organizationContext = orgContext;
    }

    /**
     * @param executionId identifier of the execution whose evidence is read
     * @return the stdout, stderr and truncated flag of its run
     * @throws ApiException 404 SANDBOX_EXECUTION_NOT_FOUND when the id is malformed, no job is linked to
     *         it, or the job has not stored any evidence
     */
    public ExecutionEvidenceResponse byId(final String executionId) {
        final UUID parsedId = parse(executionId);
        final UUID organizationId = organizationContext.currentOrganizationId();
        final GradingJobView job = gradingJobLookup.findByExecutionId(parsedId, organizationId)
                .orElseThrow(() -> notFound(executionId, "No execution exists with that identifier.", null));
        return AgentResultJson.parse(job.result()).evidence()
                .orElseThrow(() -> notFound(executionId, "The execution has no run evidence.", null));
    }

    private UUID parse(final String executionId) {
        try {
            return UUID.fromString(executionId);
        } catch (IllegalArgumentException ex) {
            throw notFound(executionId, "No execution exists with that identifier.", ex);
        }
    }

    private ApiException notFound(final String executionId, final String message, final Throwable cause) {
        final ApiException notFound = new ApiException(HttpStatus.NOT_FOUND, ErrorCode.SANDBOX_EXECUTION_NOT_FOUND,
                message, null, Map.of("executionId", executionId));
        if (cause != null) {
            notFound.initCause(cause);
        }
        return notFound;
    }
}
