package ar.edu.utn.frc.tup.p4.grading.adapter.github;

import ar.edu.utn.frc.tup.p4.grading.domain.port.PermanentDispatchException;
import ar.edu.utn.frc.tup.p4.grading.domain.target.PipelineTarget;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.net.URI;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * The HTTP layer of the GitHub Actions adapter: it owns the API base URL
 * (issue #470), builds the dispatch and the cancel requests against it and
 * reads the rate limit and the run id of the response.
 */
final class GitHubActionsHttp {

    /** Logger. */
    private static final Logger LOG = LoggerFactory.getLogger(GitHubActionsHttp.class);

    /** API version. */
    private static final String API_VERSION = "2026-03-10";

    /** Timeout of the requests and of the connection. */
    static final Duration DEFAULT_TIMEOUT = Duration.ofSeconds(10);

    /** Object mapper. */
    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    /** A workflow run id as GitHub writes it: digits, no leading zero. */
    private static final Pattern RUN_ID_PATTERN = Pattern.compile("[1-9][0-9]{0,18}");

    /** Zero literal. */
    private static final String ZERO_STR = "0";

    /** Base URI of the GitHub API; always ends with a slash. */
    private final URI apiBaseUri;

    /**
     * @param apiBaseUrl the GitHub API base URL
     * @param allowInsecureHttp whether an http:// base URL is accepted
     */
    GitHubActionsHttp(final String apiBaseUrl, final boolean allowInsecureHttp) {
        this.apiBaseUri = baseUriOf(apiBaseUrl, allowInsecureHttp);
    }

    /**
     * Builds the request that dispatches the workflow of the destination.
     *
     * @param jobId the grading job id
     * @param target destination of the dispatch (HU-10.2-T2)
     * @param token the credential of the destination
     * @return the dispatch request
     */
    @SuppressWarnings("PMD.PreserveStackTrace") // the credential cause is dropped on purpose
    HttpRequest dispatchRequest(final String jobId, final PipelineTarget target, final String token) {
        final URI uri;
        try {
            uri = apiBaseUri.resolve(String.format("repos/%s/actions/workflows/%s/dispatches",
                target.repo(), target.workflow()));
        } catch (IllegalArgumentException e) {
            throw new PermanentDispatchException("Invalid pipeline target data for URI", e);
        }

        final String jsonBody;
        try {
            jsonBody = OBJECT_MAPPER.writeValueAsString(Map.of(
                    "ref", target.ref(),
                    "inputs", Map.of("job_id", jobId),
                    "return_run_details", true
            ));
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            throw new PermanentDispatchException("Failed to serialize GitHub API request", e);
        }

        try {
            return HttpRequest.newBuilder()
                    .uri(uri)
                    .timeout(DEFAULT_TIMEOUT)
                    .header("Authorization", "Bearer " + token)
                    .header("Accept", "application/vnd.github+json")
                    .header("X-GitHub-Api-Version", API_VERSION)
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(jsonBody))
                    .build();
        } catch (IllegalArgumentException e) {
            // No cause: the JDK message quotes the whole header value, that is, the token.
            throw new PermanentDispatchException("The resolved credential is not a valid header value");
        }
    }

    /**
     * Builds the request that cancels a workflow run of the destination.
     *
     * @param target destination of the dispatch (HU-10.2-T2)
     * @param runId the workflow run to cancel
     * @param token the credential of the destination
     * @return the cancel request
     */
    HttpRequest cancelRequest(final PipelineTarget target, final String runId, final String token) {
        return cancelRequest(target.repo(), runId, token);
    }

    /**
     * Overload of cancelRequest that receives the repository name explicitly (issue #560).
     * Used when the repository may have changed after dispatch.
     *
     * @param repo the repository name to cancel on
     * @param runId the workflow run to cancel
     * @param token the credential token
     * @return the cancel request
     */
    @SuppressWarnings({"PMD.PreserveStackTrace", "PMD.AvoidThrowingNewInstanceOfSameException"})
    HttpRequest cancelRequest(final String repo, final String runId, final String token) {
        final URI uri = apiBaseUri.resolve(String.format("repos/%s/actions/runs/%s/cancel", repo, runId));
        try {
            return HttpRequest.newBuilder()
                    .uri(uri)
                    .timeout(DEFAULT_TIMEOUT)
                    .header("Authorization", "Bearer " + token)
                    .header("Accept", "application/vnd.github+json")
                    .header("X-GitHub-Api-Version", API_VERSION)
                    .POST(HttpRequest.BodyPublishers.noBody())
                    .build();
        } catch (IllegalArgumentException e) {
            // No cause: the JDK message quotes the whole header value, that is, the token.
            throw new IllegalArgumentException("The resolved credential is not a valid header value");
        }
    }

    /**
     * Rate limit as GitHub sends it: Retry-After or a depleted quota.
     *
     * @param response the raw dispatch response
     * @return true when retrying can clear the 403
     */
    boolean isSecondaryRateLimited(final HttpResponse<String> response) {
        final HttpHeaders headers = response.headers();
        if (headers == null) {
            return false;
        }
        final boolean retryAfter = headers.firstValue("retry-after")
                .map(value -> !value.isBlank()).orElse(false);
        final String remaining = headers.firstValue("x-ratelimit-remaining").orElse("1");
        return retryAfter || ZERO_STR.equals(remaining);
    }

    /**
     * Reads {@code Retry-After} in seconds from the GitHub response.
     *
     * @param response the raw dispatch response
     * @return seconds to wait, or {@code null} when absent or unreadable
     */
    Long retryAfterSeconds(final HttpResponse<String> response) {
        final HttpHeaders headers = response.headers();
        if (headers == null) {
            return null;
        }
        final String retryAfter = headers.firstValue("retry-after").orElse(null);
        if (retryAfter == null || retryAfter.isBlank()) {
            return null;
        }
        try {
            final long seconds = Long.parseLong(retryAfter.trim());
            if (seconds < 0) {
                LOG.debug("Ignoring negative Retry-After header: {}", retryAfter);
                return null;
            }
            return seconds;
        } catch (NumberFormatException e) {
            LOG.debug("Ignoring non-numeric Retry-After header: {}", retryAfter);
            return null;
        }
    }

    /**
     * Reads the workflow run id that GitHub returns when it accepts a dispatch.
     *
     * @param body the raw dispatch response body
     * @return the run id, or {@code null} when GitHub did not send it
     */
    String parseRunId(final String body) {
        if (body == null || body.isBlank()) {
            return null;
        }
        try {
            final JsonNode runId = OBJECT_MAPPER.readTree(body).path("workflow_run_id");
            if (isRunId(runId)) {
                return runId.asText();
            }
            if (!runId.isMissingNode()) {
                LOG.warn("Ignoring a workflow_run_id that is not a positive whole number");
            }
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            LOG.warn("Failed to parse workflow_run_id from GitHub response", e);
        }
        return null;
    }

    // The id ends up in the cancel path, so only a positive whole number is a run id.
    private static boolean isRunId(final JsonNode runId) {
        if (runId.isIntegralNumber() && runId.canConvertToLong()) {
            return runId.asLong() > 0;
        }
        return runId.isTextual() && RUN_ID_PATTERN.matcher(runId.asText()).matches();
    }

    /**
     * Normalizes the configured base URL, naming the property when it is wrong.
     *
     * @param apiBaseUrl the configured GitHub API base URL
     * @param allowInsecureHttp whether an http:// base URL is accepted
     * @return the normalized base URI, slash-terminated
     */
    private static URI baseUriOf(final String apiBaseUrl, final boolean allowInsecureHttp) {
        try {
            return GitHubRefUri.baseUrl(apiBaseUrl, allowInsecureHttp);
        } catch (final IllegalArgumentException ex) {
            throw new IllegalArgumentException(
                    "app.github.api-base-url is invalid: " + ex.getMessage(), ex);
        }
    }
}
