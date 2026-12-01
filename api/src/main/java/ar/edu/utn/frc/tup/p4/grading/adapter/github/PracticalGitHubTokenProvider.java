package ar.edu.utn.frc.tup.p4.grading.adapter.github;

import ar.edu.utn.frc.tup.p4.authz.InvalidatableServiceTokenProvider;
import ar.edu.utn.frc.tup.p4.authz.ServiceTokenProvider;
import ar.edu.utn.frc.tup.p4.grading.domain.port.GitHubTokenProvider;
import ar.edu.utn.frc.tup.p4.grading.domain.port.PermanentDownloadException;
import ar.edu.utn.frc.tup.p4.grading.domain.port.TransientDownloadException;
import ar.edu.utn.frc.tup.p4.shared.TestsScope;
import java.net.http.HttpClient;
import java.net.http.HttpResponse;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/** Requests one repository-scoped GitHub App token using the shared tenant-aware authz provider. */
public final class PracticalGitHubTokenProvider implements GitHubTokenProvider {

    /** Lowest successful status. */
    private static final int HTTP_OK_MIN = 200;
    /** First status after the successful range. */
    private static final int HTTP_OK_BOUND = 300;
    /** Request timeout status. */
    private static final int HTTP_REQUEST_TIMEOUT = 408;
    /** Rate-limit status. */
    private static final int HTTP_TOO_MANY_REQUESTS = 429;
    /** Status Practical answers when it rejects the service token. */
    private static final int HTTP_UNAUTHORIZED = 401;
    /** First server-error status. */
    private static final int HTTP_SERVER_ERROR = 500;

    /** Shared Users-backed service token provider. */
    private final ServiceTokenProvider serviceTokens;
    /** Practical installation-token settings. */
    private final PracticalGitHubTokenProperties properties;
    /** Repository-scoped installation-token transport. */
    private final PracticalRepositoryTokenClient repositoryTokens;

    /**
     * @param tokenProvider shared service token provider
     * @param tokenProperties Practical installation-token settings
     */
    public PracticalGitHubTokenProvider(final ServiceTokenProvider tokenProvider,
            final PracticalGitHubTokenProperties tokenProperties) {
        this(tokenProvider, tokenProperties, Clock.systemUTC(),
                HttpClient.newBuilder().connectTimeout(Duration.ofMillis(tokenProperties.timeoutMs())).build());
    }

    PracticalGitHubTokenProvider(final ServiceTokenProvider tokenProvider,
            final PracticalGitHubTokenProperties tokenProperties, final Clock timeSource,
            final HttpClient httpClient) {
        serviceTokens = Objects.requireNonNull(tokenProvider, "tokenProvider");
        properties = Objects.requireNonNull(tokenProperties, "properties");
        repositoryTokens = new PracticalRepositoryTokenClient(tokenProperties, timeSource, httpClient);
    }

    /** Legacy non-tenant entry point is deliberately fail-closed. */
    @Override
    public String tokenFor(final String... repos) {
        return tokenFor(null, repos);
    }

    @Override
    public String tokenFor(final UUID organizationId, final String... repos) {
        final String repo = oneRepo(repos);
        if (organizationId == null) {
            throw new PermanentDownloadException("A persisted organization is required for Practical credentials");
        }
        HttpResponse<String> response = repositoryTokens.post(repo, serviceToken(organizationId));
        // A rejected service token may be stale: drop the cached one and retry once with a fresh one.
        if (response.statusCode() == HTTP_UNAUTHORIZED
                && serviceTokens instanceof InvalidatableServiceTokenProvider fresh) {
            fresh.invalidate();
            response = repositoryTokens.post(repo, serviceToken(organizationId));
        }
        if (isSuccess(response.statusCode())) {
            return repositoryTokens.parse(repo, response.body());
        }
        throw failureOf(response, repo);
    }

    private String serviceToken(final UUID organizationId) {
        return serviceTokens.token(properties.audience(), List.of(properties.scope()), null, organizationId);
    }

    // The repo is a validated plain owner/name, safe to echo; the response body never is.
    private static RuntimeException failureOf(final HttpResponse<String> response, final String repo) {
        final int status = response.statusCode();
        final Long retryAfter = retryAfterSeconds(response);
        final String message = "Practical returned HTTP " + status + " for " + repo;
        if (status == HTTP_REQUEST_TIMEOUT || status == HTTP_TOO_MANY_REQUESTS || status >= HTTP_SERVER_ERROR) {
            return new TransientDownloadException(message, status, retryAfter);
        }
        return new PermanentDownloadException(message);
    }

    private static boolean isSuccess(final int status) {
        return status >= HTTP_OK_MIN && status < HTTP_OK_BOUND;
    }

    private static Long retryAfterSeconds(final HttpResponse<String> response) {
        return response.headers().firstValue("retry-after")
                .map(String::trim)
                .filter(value -> !value.isEmpty())
                .map(PracticalGitHubTokenProvider::positiveLongOrNull)
                .orElse(null);
    }

    private static Long positiveLongOrNull(final String value) {
        try {
            final long seconds = Long.parseLong(value);
            return seconds < 0 ? null : seconds;
        } catch (final NumberFormatException ex) {
            return null;
        }
    }

    private static String oneRepo(final String... repos) {
        if (repos == null || repos.length != 1) {
            throw new IllegalArgumentException("exactly one repo is required per installation token");
        }
        final String repo = repos[0];
        if (repo == null || !repo.matches(TestsScope.REPO_PATTERN)) {
            throw new IllegalArgumentException("repo must be a plain owner/name");
        }
        return repo;
    }
}
