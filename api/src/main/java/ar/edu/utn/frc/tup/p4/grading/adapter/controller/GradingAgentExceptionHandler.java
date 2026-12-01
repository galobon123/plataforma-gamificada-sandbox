package ar.edu.utn.frc.tup.p4.grading.adapter.controller;

import ar.edu.utn.frc.tup.p4.grading.domain.InvalidAgentResultException;
import ar.edu.utn.frc.tup.p4.grading.domain.JobAlreadyClaimedException;
import ar.edu.utn.frc.tup.p4.grading.domain.JobNotReadyException;
import ar.edu.utn.frc.tup.p4.grading.domain.JobNotServableException;
import ar.edu.utn.frc.tup.p4.grading.domain.ResultJobMismatchException;
import ar.edu.utn.frc.tup.p4.grading.domain.StaleClaimException;
import ar.edu.utn.frc.tup.p4.grading.domain.composition.ManifestVersionRefusedException;
import ar.edu.utn.frc.tup.p4.grading.domain.config.GradingParseException;
import ar.edu.utn.frc.tup.p4.grading.domain.config.InvalidGradingConfigurationException;
import ar.edu.utn.frc.tup.p4.grading.domain.manifest.GradingJobNotFoundException;
import ar.edu.utn.frc.tup.p4.grading.domain.manifest.ManifestUnavailableException;
import ar.edu.utn.frc.tup.p4.shared.errors.ErrorCode;
import ar.edu.utn.frc.tup.p4.shared.errors.ProblemFactory;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.HandlerMapping;

import java.util.Map;

// Scoped to the agent controller and ordered right after the agent
// authentication advice, so it runs before the shared Exception catch-all.
/**
 * Serializes the failures of the agent routes as {@code application/problem+json}
 * (RFC 9457) with a stable {@code code}. No body carries a run id or an
 * internal message.
 */
@RestControllerAdvice(assignableTypes = GradingAgentController.class)
@Order(Ordered.HIGHEST_PRECEDENCE + 1)
public class GradingAgentExceptionHandler {

    /** Logger of the advice. */
    private static final Logger LOG = LoggerFactory.getLogger(GradingAgentExceptionHandler.class);

    /** Name of the job id in the problem's {@code params}. */
    private static final String JOB_ID_PARAM = "jobId";

    /** Name of the job id in the path, {@code grading-jobs/{id}}. */
    private static final String JOB_ID_VARIABLE = "id";

    /** Detail for a job that does not exist. */
    private static final String NOT_FOUND_DETAIL = "The grading job does not exist.";

    /** Detail for a job already claimed by another run. */
    private static final String ALREADY_CLAIMED_DETAIL = "The grading job is not available to this run.";

    /** Detail for a pending job. */
    private static final String NOT_READY_DETAIL = "The grading job is not ready yet; retry later.";

    /** Detail for a job in a final state. */
    private static final String NOT_SERVABLE_DETAIL = "The grading job is not in a state that can be served.";

    /** Detail for a result from a run that does not own the job. */
    private static final String STALE_CLAIM_DETAIL = "The grading job is not running for this run.";

    /** Fixed detail for a job whose manifest cannot be built. */
    private static final String MANIFEST_UNAVAILABLE_DETAIL = "The grading job cannot be graded.";

    /** Fixed detail for a job whose manifest version the caller cannot take. */
    private static final String VERSION_UNSUPPORTED_DETAIL =
            "The grading job needs a manifest version this agent cannot take.";

    /** Fixed detail for a job whose stored grading configuration cannot be read. */
    private static final String STORED_CONFIG_UNREADABLE_DETAIL = "The grading job configuration cannot be read.";

    /** Detail for a result request without Content-Length. */
    private static final String LENGTH_REQUIRED_DETAIL = "The result request must declare a Content-Length.";

    /** Detail for a result over the size cap. */
    private static final String TOO_LARGE_DETAIL = "The result exceeds the maximum accepted size.";

    /** Detail for a result body shorter than declared. */
    private static final String BODY_INCOMPLETE_DETAIL = "The result body is incomplete.";

    /** Detail for a result that is not one UTF-8 JSON object. */
    private static final String INVALID_DETAIL = "The result is not a valid JSON object.";

    /** Detail for a result whose job_id is not the job of the path. */
    private static final String JOB_MISMATCH_DETAIL = "The result job_id does not match the job.";

    /** Builds every problem body. */
    private final ProblemFactory problems;

    /**
     * @param problemFactory builds the problem bodies
     */
    public GradingAgentExceptionHandler(final ProblemFactory problemFactory) {
        this.problems = problemFactory;
    }

    /**
     * @param ex the missing job exception
     * @param request the request that named the job
     * @return a problem+json response with HTTP 404
     */
    @ExceptionHandler(GradingJobNotFoundException.class)
    public ResponseEntity<ProblemDetail> handleNotFound(
            final GradingJobNotFoundException ex, final HttpServletRequest request) {
        return problems.of(HttpStatus.NOT_FOUND, ErrorCode.SANDBOX_GRADING_JOB_NOT_FOUND, NOT_FOUND_DETAIL, request)
                .param(JOB_ID_PARAM, jobId(request))
                .response();
    }

    /**
     * @param ex the claim conflict exception
     * @param request the request that tried to claim the job
     * @return a problem+json response with HTTP 409 that omits the winning run
     */
    @ExceptionHandler(JobAlreadyClaimedException.class)
    public ResponseEntity<ProblemDetail> handleAlreadyClaimed(
            final JobAlreadyClaimedException ex, final HttpServletRequest request) {
        return problems.of(HttpStatus.CONFLICT, ErrorCode.SANDBOX_JOB_ALREADY_CLAIMED, ALREADY_CLAIMED_DETAIL, request)
                .param(JOB_ID_PARAM, jobId(request))
                .response();
    }

    /**
     * @param ex the pending job exception
     * @param request the request that asked for the manifest
     * @return a problem+json response with HTTP 409 for a retryable condition
     */
    @ExceptionHandler(JobNotReadyException.class)
    public ResponseEntity<ProblemDetail> handleNotReady(
            final JobNotReadyException ex, final HttpServletRequest request) {
        LOG.warn("Grading job not ready for {}: {}", request.getRequestURI(), ex.getMessage());
        return problems.of(HttpStatus.CONFLICT, ErrorCode.JOB_NOT_READY, NOT_READY_DETAIL, request)
                .param(JOB_ID_PARAM, jobId(request))
                .response();
    }

    /**
     * @param ex the terminal job exception
     * @param request the request that asked for the manifest
     * @return a problem+json response with HTTP 409 for a final condition
     */
    @ExceptionHandler(JobNotServableException.class)
    public ResponseEntity<ProblemDetail> handleNotServable(
            final JobNotServableException ex, final HttpServletRequest request) {
        return problems.of(HttpStatus.CONFLICT, ErrorCode.SANDBOX_JOB_NOT_SERVABLE, NOT_SERVABLE_DETAIL, request)
                .param(JOB_ID_PARAM, jobId(request))
                .response();
    }

    /**
     * @param ex the stale claim exception
     * @param request the request that delivered the result
     * @return a problem+json response with HTTP 409 that omits the run id
     */
    @ExceptionHandler(StaleClaimException.class)
    public ResponseEntity<ProblemDetail> handleStaleClaim(
            final StaleClaimException ex, final HttpServletRequest request) {
        return problems.of(HttpStatus.CONFLICT, ErrorCode.SANDBOX_STALE_CLAIM, STALE_CLAIM_DETAIL, request)
                .param(JOB_ID_PARAM, jobId(request))
                .response();
    }

    /**
     * @param ex the manifest failure; its message goes to the log only
     * @param request the request that asked for the manifest
     * @return a problem+json response with HTTP 500 and a fixed detail
     */
    @ExceptionHandler(ManifestUnavailableException.class)
    public ResponseEntity<ProblemDetail> handleManifestUnavailable(
            final ManifestUnavailableException ex, final HttpServletRequest request) {
        LOG.error("Manifest unavailable for {}: {}", request.getRequestURI(), ex.getMessage(), ex);
        return problems.of(HttpStatus.INTERNAL_SERVER_ERROR, ErrorCode.SANDBOX_MANIFEST_UNAVAILABLE,
                MANIFEST_UNAVAILABLE_DETAIL, request)
                .param(JOB_ID_PARAM, jobId(request))
                .response();
    }

    /**
     * @param ex the refused claim; its decision goes to the log only
     * @param request the request that asked for the manifest
     * @return a problem+json response with HTTP 409; the job stays unclaimed
     */
    @ExceptionHandler(ManifestVersionRefusedException.class)
    public ResponseEntity<ProblemDetail> handleManifestVersionRefused(
            final ManifestVersionRefusedException ex, final HttpServletRequest request) {
        LOG.warn("Manifest version refused for {}: {}", request.getRequestURI(), ex.decision());
        return problems.of(HttpStatus.CONFLICT, ErrorCode.SANDBOX_MANIFEST_VERSION_UNSUPPORTED,
                VERSION_UNSUPPORTED_DETAIL, request)
                .param(JOB_ID_PARAM, jobId(request))
                .response();
    }

    /**
     * @param ex the unreadable stored config failure; its message goes to the log only
     * @param request the request that asked for config or delivered the result
     * @return a problem+json response with HTTP 500 and a fixed detail
     */
    @ExceptionHandler({GradingParseException.class, InvalidGradingConfigurationException.class})
    public ResponseEntity<ProblemDetail> handleGradingParse(
            final GradingParseException ex, final HttpServletRequest request) {
        LOG.error("Stored grading config unreadable for {}: {}", request.getRequestURI(), ex.getMessage(), ex);
        return problems.of(HttpStatus.INTERNAL_SERVER_ERROR, ErrorCode.SANDBOX_STORED_CONFIG_UNREADABLE,
                STORED_CONFIG_UNREADABLE_DETAIL, request)
                .param(JOB_ID_PARAM, jobId(request))
                .response();
    }

    /**
     * @param ex the missing Content-Length exception
     * @param request the request that delivered the result
     * @return a problem+json response with HTTP 400
     */
    @ExceptionHandler(ResultLengthRequiredException.class)
    public ResponseEntity<ProblemDetail> handleResultLengthRequired(
            final ResultLengthRequiredException ex, final HttpServletRequest request) {
        return problems.of(HttpStatus.BAD_REQUEST, ErrorCode.SANDBOX_RESULT_LENGTH_REQUIRED,
                LENGTH_REQUIRED_DETAIL, request)
                .param(JOB_ID_PARAM, jobId(request))
                .response();
    }

    /**
     * @param ex the oversized result exception
     * @param request the request that delivered the result
     * @return a problem+json response with HTTP 413
     */
    @ExceptionHandler(ResultTooLargeException.class)
    public ResponseEntity<ProblemDetail> handleResultTooLarge(
            final ResultTooLargeException ex, final HttpServletRequest request) {
        return problems.of(HttpStatus.PAYLOAD_TOO_LARGE, ErrorCode.SANDBOX_RESULT_TOO_LARGE, TOO_LARGE_DETAIL, request)
                .param(JOB_ID_PARAM, jobId(request))
                .param("max", ex.getMaxBytes())
                .response();
    }

    /**
     * @param ex the short or failed read; logged by URI only
     * @param request the request that delivered the result
     * @return a problem+json response with HTTP 400
     */
    @ExceptionHandler(ResultBodyIncompleteException.class)
    public ResponseEntity<ProblemDetail> handleResultBodyIncomplete(
            final ResultBodyIncompleteException ex, final HttpServletRequest request) {
        LOG.warn("Incomplete result body for {}", request.getRequestURI());
        return problems.of(HttpStatus.BAD_REQUEST, ErrorCode.SANDBOX_RESULT_BODY_INCOMPLETE,
                BODY_INCOMPLETE_DETAIL, request)
                .param(JOB_ID_PARAM, jobId(request))
                .response();
    }

    /**
     * @param ex the invalid content exception; its message is not echoed
     * @param request the request that delivered the result
     * @return a problem+json response with HTTP 400
     */
    @ExceptionHandler(InvalidAgentResultException.class)
    public ResponseEntity<ProblemDetail> handleResultInvalid(
            final InvalidAgentResultException ex, final HttpServletRequest request) {
        return problems.of(HttpStatus.BAD_REQUEST, ErrorCode.SANDBOX_RESULT_INVALID, INVALID_DETAIL, request)
                .param(JOB_ID_PARAM, jobId(request))
                .response();
    }

    /**
     * @param ex the job_id mismatch exception; the received value is not echoed
     * @param request the request that delivered the result
     * @return a problem+json response with HTTP 400
     */
    @ExceptionHandler(ResultJobMismatchException.class)
    public ResponseEntity<ProblemDetail> handleResultJobMismatch(
            final ResultJobMismatchException ex, final HttpServletRequest request) {
        return problems.of(HttpStatus.BAD_REQUEST, ErrorCode.SANDBOX_RESULT_JOB_MISMATCH, JOB_MISMATCH_DETAIL, request)
                .param(JOB_ID_PARAM, jobId(request))
                .response();
    }

    // The path variable, not the exception: most of them do not carry the id,
    // and the path is what the agent asked about.
    private static Long jobId(final HttpServletRequest request) {
        final Object variables = request.getAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE);
        if (variables instanceof Map<?, ?> map && map.get(JOB_ID_VARIABLE) instanceof String raw) {
            try {
                return Long.valueOf(raw);
            } catch (NumberFormatException notALong) {
                return null;
            }
        }
        return null;
    }
}
