package ar.edu.utn.frc.tup.p4.grading.adapter.github;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.net.URI;

/**
 * GitHub download settings and retry backoff (HU-1.2-T4): an optional static
 * token for explicit local/demo/test use, download tuning and the attempt cap;
 * the token is never logged. Production obtains per-repository tokens through
 * {@link PracticalGitHubTokenProvider} instead.
 * The API base URL also points the dispatch and the cancel (issue #470).
 * @param token the optional static read-only token
 * @param apiBaseUrl GitHub API base URL, https unless insecure http is allowed
 * @param allowInsecureHttp accept an http:// base URL
 * @param maxTarballBytes largest accepted tarball, in bytes
 * @param timeoutMs request and connection timeout, in milliseconds
 * @param maxDownloadAttempts retries tolerated after a failed download, so the
 *        job is attempted at most this many times plus the first try
 * @param backoffInitialMs delay of the first retry, in milliseconds
 * @param backoffMultiplier growth factor between retries (at least 1)
 * @param backoffMaxMs ceiling for any single retry, in milliseconds
 */
@ConfigurationProperties(prefix = "app.github")
public record GitHubProperties(String token,
        @DefaultValue("https://api.github.com") String apiBaseUrl,
        @DefaultValue("false") boolean allowInsecureHttp,
        @DefaultValue("10485760") long maxTarballBytes,
        @DefaultValue("10000") long timeoutMs,
        @DefaultValue("3") int maxDownloadAttempts,
        @DefaultValue("1000") long backoffInitialMs,
        @DefaultValue("2") double backoffMultiplier,
        @DefaultValue("30000") long backoffMaxMs) {

    /** Rejects missing or invalid settings; the static token is optional. */
    public GitHubProperties {
        if (apiBaseUrl == null || apiBaseUrl.isBlank()) {
            throw new IllegalArgumentException("app.github.api-base-url must not be blank");
        }
        if (!allowInsecureHttp && isInsecureHttp(apiBaseUrl)) {
            throw new IllegalArgumentException("app.github.api-base-url must use https unless "
                    + "app.github.allow-insecure-http is true");
        }
        if (maxTarballBytes <= 0) {
            throw new IllegalArgumentException("app.github.max-tarball-bytes must be positive");
        }
        if (timeoutMs <= 0) {
            throw new IllegalArgumentException("app.github.timeout-ms must be positive");
        }
        if (maxDownloadAttempts <= 0) {
            throw new IllegalArgumentException(
                    "app.github.max-download-attempts must be at least 1");
        }
        if (backoffInitialMs < 0) {
            throw new IllegalArgumentException(
                    "app.github.backoff-initial-ms must not be negative");
        }
        if (backoffMaxMs < backoffInitialMs) {
            throw new IllegalArgumentException(
                    "app.github.backoff-max-ms must not be below the initial backoff");
        }
        if (Double.isNaN(backoffMultiplier) || backoffMultiplier < 1) {
            throw new IllegalArgumentException(
                    "app.github.backoff-multiplier must be at least 1");
        }
    }

    /** Redacted on purpose: never exposes the token. */
    @Override
    public String toString() {
        return "GitHubProperties[token=***]";
    }

    /**
     * @param url the configured base URL
     * @return true when the URL uses the http scheme
     */
    private static boolean isInsecureHttp(final String url) {
        try {
            return "http".equalsIgnoreCase(URI.create(url.trim()).getScheme());
        } catch (final IllegalArgumentException ex) {
            return false;
        }
    }
}
