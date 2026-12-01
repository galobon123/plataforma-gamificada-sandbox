package ar.edu.utn.frc.tup.p4.shared.errors;

import org.springframework.http.HttpStatus;

/**
 * Closed, stable set of the codes the API emits in the {@code code}
 * property of an {@code application/problem+json} response: no other
 * value may ever be emitted, and a code is never renamed or reused
 * (issue #287, rule 8). Business codes carry the {@code SANDBOX_} prefix;
 * HTTP-layer codes are the platform's shared generics, which mean the same
 * in every service. Before issue #287 the names had neither convention.
 */
public enum ErrorCode {

    // --- Executions (HU-03) ---

    /**
     * The requested language/profile identifier is not in the catalog.
     */
    SANDBOX_UNSUPPORTED_LANGUAGE,



    /**
     * The request is missing the required idempotency key.
     */
    SANDBOX_MISSING_IDEMPOTENCY_KEY,

    /**
     * The idempotency key was reused with a different request payload.
     */
    SANDBOX_IDEMPOTENCY_CONFLICT,

    /**
     * The execution queue has reached its capacity.
     */
    SANDBOX_QUEUE_FULL,

    /**
     * The student already has the maximum number of concurrent executions.
     */
    SANDBOX_STUDENT_LIMIT_EXCEEDED,

    /**
     * The referenced execution does not exist.
     */
    SANDBOX_EXECUTION_NOT_FOUND,

    /**
     * The referenced dry-run does not exist (HU-9.2-T6).
     */
    SANDBOX_DRY_RUN_NOT_FOUND,

    /**
     * The execution cannot be re-run because its last status is not
     * {@code INTERNAL_ERROR} (issue #555).
     */
    SANDBOX_EXECUTION_NOT_REGRADABLE,

    // --- Agent authentication (HU-5.3) ---

    /**
     * The agent's OIDC token has expired.
     */
    SANDBOX_TOKEN_EXPIRED,

    /**
     * The agent's token is invalid or malformed.
     */
    SANDBOX_INVALID_TOKEN,

    /**
     * The agent's per-job token already claimed its job and cannot be reused.
     */
    SANDBOX_TOKEN_ALREADY_USED,

    /**
     * The agent's token is signed with a key GitHub does not publish.
     */
    SANDBOX_UNKNOWN_KEY_ID,

    // --- Grading jobs, as the agent sees them ---

    /**
     * The agent's grading job is over its request limit.
     */
    RATE_LIMITED,

    /**
     * The grading job does not exist.
     */
    SANDBOX_GRADING_JOB_NOT_FOUND,

    /**
     * The grading job is not available to this run.
     */
    SANDBOX_JOB_ALREADY_CLAIMED,

    /**
     * The grading job is not ready yet. The one business code without the
     * {@code SANDBOX_} prefix: the grader-agent, deployed apart, compares this
     * exact value to retry, so it kept the name it had (issue #287).
     */
    JOB_NOT_READY,

    /**
     * The grading job is not in a state that can be served.
     */
    SANDBOX_JOB_NOT_SERVABLE,

    /**
     * The grading job is not running for this run.
     */
    SANDBOX_STALE_CLAIM,

    /**
     * The grading job cannot be graded (no usable manifest).
     */
    SANDBOX_MANIFEST_UNAVAILABLE,

    /**
     * The job needs a manifest version the calling agent did not announce or this deployment does not grade.
     */
    SANDBOX_MANIFEST_VERSION_UNSUPPORTED,

    /**
     * The stored grading configuration is unreadable or malformed.
     */
    SANDBOX_STORED_CONFIG_UNREADABLE,

    /**
     * The result request does not declare a Content-Length.
     */
    SANDBOX_RESULT_LENGTH_REQUIRED,

    /**
     * The result exceeds the maximum accepted size.
     */
    SANDBOX_RESULT_TOO_LARGE,

    /**
     * The result body ended before its declared length.
     */
    SANDBOX_RESULT_BODY_INCOMPLETE,

    /**
     * The result is not a valid JSON object.
     */
    SANDBOX_RESULT_INVALID,

    /**
     * The result's job_id does not match the job.
     */
    SANDBOX_RESULT_JOB_MISMATCH,

    // --- Grading profile catalog administration (HU-8.2) ---

    /**
     * The grading profile does not exist.
     */
    SANDBOX_PROFILE_NOT_FOUND,

    /**
     * A grading profile with that id already exists.
     */
    SANDBOX_PROFILE_ALREADY_EXISTS,

    /**
     * The profile is well formed but breaks a domain rule; the problem's
     * {@code params.field} names the offending field.
     */
    SANDBOX_PROFILE_INVALID,

    /**
     * The change would break grading jobs that are in flight with the profile.
     */
    SANDBOX_PROFILE_IN_USE,

    // --- Grading configuration (HU-8.3) ---

    /**
     * The draft grading.yml does not pass the dispatch validation.
     */
    SANDBOX_INVALID_GRADING_CONFIG,

    // --- Execution targets administration (HU-10.1) ---

    /**
     * The execution target does not exist.
     */
    SANDBOX_PIPELINE_TARGET_NOT_FOUND,

    /**
     * An execution target with that name already exists (case-insensitive).
     */
    SANDBOX_PIPELINE_TARGET_NAME_TAKEN,

    /**
     * The default execution target cannot be deactivated or deleted.
     */
    SANDBOX_PIPELINE_TARGET_DEFAULT_PROTECTED,

    /**
     * The execution target cannot be deleted or modified because it is in use.
     */
    SANDBOX_PIPELINE_TARGET_IN_USE,

    /**
     * Concurrent modification of the default execution target conflicted.
     */
    SANDBOX_PIPELINE_TARGET_CONFLICT,

    /**
     * The execution target request violates a business rule.
     */
    SANDBOX_PIPELINE_TARGET_INVALID,

    /**
     * The requested execution target kind is not supported yet.
     */
    SANDBOX_PIPELINE_TARGET_KIND_UNSUPPORTED,

    // --- Pipeline target assignment (HU-10.3) ---

    /**
     * The challenge already has deliveries, so its pipeline target cannot change.
     */
    SANDBOX_TARGET_ASSIGNMENT_LOCKED,

    /**
     * The target is inactive or not assignable.
     */
    SANDBOX_TARGET_NOT_ASSIGNABLE,

    /**
     * No active default pipeline target is configured to serve the challenge.
     */
    SANDBOX_PIPELINE_TARGET_UNAVAILABLE,

    // --- Dry-run per-challenge limits (HU-9.4) ---

    /**
     * The challenge reached its maximum dry-runs per window limit.
     */
    SANDBOX_DRY_RUN_RATE_LIMITED,

    /**
     * The challenge already has a dry-run in flight.
     */
    SANDBOX_DRY_RUN_IN_PROGRESS,

    // --- HTTP layer, not domain ---

    /**
     * One or more fields, headers or parameters fail validation; the
     * problem's {@code errors[]} lists them.
     */
    VALIDATION_ERROR,

    /**
     * The request has no identity.
     */
    UNAUTHENTICATED,

    /**
     * The identity is not allowed to perform the action.
     */
    FORBIDDEN,

    /**
     * The path is not mapped.
     */
    ROUTE_NOT_FOUND,

    /**
     * The request cannot be read (malformed JSON, unknown property), or any
     * other 4xx the HTTP layer raises.
     */
    BAD_REQUEST,

    /**
     * The route does not support the HTTP method.
     */
    METHOD_NOT_ALLOWED,

    /**
     * No representation satisfies the {@code Accept} header.
     */
    NOT_ACCEPTABLE,

    /**
     * The client took too long to send the request.
     */
    TIMEOUT,

    /**
     * The request conflicts with the resource's state.
     */
    CONFLICT,

    /**
     * The request body exceeds the accepted size.
     */
    PAYLOAD_TOO_LARGE,

    /**
     * The request's {@code Content-Type} is not supported.
     */
    UNSUPPORTED_MEDIA_TYPE,

    /**
     * A dependency does not answer; {@code params.dependency} names it
     * ({@code github} for the agent's signing keys).
     */
    SERVICE_UNAVAILABLE,

    /**
     * An unexpected failure; the response never says why.
     */
    INTERNAL_ERROR;

    /**
     * The code of an error that only has a status: a Spring
     * {@code ErrorResponse}, or a container {@code sendError}. Before issue
     * #287 the code was {@code HttpStatus.name()}, an open set; this maps
     * the statuses the API can produce to the shared generics and closes the
     * rest by status class.
     *
     * @param status the response status
     * @return the code for that status
     */
    public static ErrorCode forStatus(final HttpStatus status) {
        return switch (status) {
            case BAD_REQUEST -> BAD_REQUEST;
            case UNAUTHORIZED -> UNAUTHENTICATED;
            case FORBIDDEN -> FORBIDDEN;
            // Only unmapped paths reach a status-only 404: every missing
            // resource of the API has a code of its own.
            case NOT_FOUND -> ROUTE_NOT_FOUND;
            case METHOD_NOT_ALLOWED -> METHOD_NOT_ALLOWED;
            case NOT_ACCEPTABLE -> NOT_ACCEPTABLE;
            case REQUEST_TIMEOUT -> TIMEOUT;
            case CONFLICT -> CONFLICT;
            case PAYLOAD_TOO_LARGE -> PAYLOAD_TOO_LARGE;
            case UNSUPPORTED_MEDIA_TYPE -> UNSUPPORTED_MEDIA_TYPE;
            case TOO_MANY_REQUESTS -> RATE_LIMITED;
            case SERVICE_UNAVAILABLE -> SERVICE_UNAVAILABLE;
            default -> status.is4xxClientError() ? BAD_REQUEST : INTERNAL_ERROR;
        };
    }
}
