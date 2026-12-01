package ar.edu.utn.frc.tup.p4.grading.adapter.github;

import ar.edu.utn.frc.tup.p4.executions.domain.RepoRef;
import ar.edu.utn.frc.tup.p4.grading.domain.port.GitHubContentsClient;
import ar.edu.utn.frc.tup.p4.grading.domain.port.GitHubTokenProvider;
import ar.edu.utn.frc.tup.p4.grading.domain.port.PermanentDownloadException;
import ar.edu.utn.frc.tup.p4.grading.domain.port.TarballTooLargeDownloadException;
import ar.edu.utn.frc.tup.p4.grading.domain.port.TransientDownloadException;
import java.io.IOException;
import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Real GitHub tarball downloader (HU-1.2). Sends the read-only token returned
 * by the {@link GitHubTokenProvider} for the requested repository (production
 * uses one Practical installation token per ref, see
 * {@code PracticalGitHubTokenProvider}), follows the endpoint redirect (in the
 * reader) and aborts downloads that exceed the configured maximum size.
 */
public final class GitHubContentsClientHttp implements GitHubContentsClient {

    /** Lowest 2xx code: everything in [200, 300) is a successful download. */
    private static final int HTTP_OK = 200;

    /** First status code after the 2xx range. */
    private static final int HTTP_MULTIPLE_CHOICES = 300;

    /** GitHub rate-limit code: retryable. */
    private static final int HTTP_TOO_MANY_REQUESTS = 429;

    /** First server-error code: retryable. */
    private static final int HTTP_SERVER_ERROR = 500;

    /** Base URI of the GitHub API; always ends with a slash. */
    private final URI baseUri;

    /** Largest accepted tarball, in bytes. */
    private final long maxTarballBytes;

    /** Provider of the per-repo read-only token. */
    private final GitHubTokenProvider tokenProvider;

    /** The raw HTTP reader strategy; defaults to the asynchronous one. */
    private final TarballHttpReader httpReader;

    /**
     * Uses the default asynchronous HTTP reader.
     *
     * @param targetUri GitHub API base URL
     * @param sizeLimit the largest tarball accepted, in bytes
     * @param requestTimeout the timeout of the whole download
     * @param provider provider of the per-repo token
     */
    public GitHubContentsClientHttp(final String targetUri, final long sizeLimit,
            final Duration requestTimeout, final GitHubTokenProvider provider) {
        this(targetUri, sizeLimit, requestTimeout, provider, null, false);
    }

    /**
     * @param targetUri GitHub API base URL
     * @param sizeLimit the largest tarball accepted, in bytes
     * @param requestTimeout the timeout of the whole download
     * @param provider provider of the per-repo token
     * @param reader the raw HTTP reader; when null the default one is built
     */
    public GitHubContentsClientHttp(final String targetUri, final long sizeLimit,
            final Duration requestTimeout, final GitHubTokenProvider provider,
            final TarballHttpReader reader) {
        this(targetUri, sizeLimit, requestTimeout, provider, reader, false);
    }

    /**
     * @param targetUri GitHub API base URL
     * @param sizeLimit the largest tarball accepted, in bytes
     * @param requestTimeout the timeout of the whole download
     * @param provider provider of the per-repo token
     * @param reader the raw HTTP reader; when null the default one is built
     * @param allowInsecureHttp whether an http:// base URL is accepted
     */
    public GitHubContentsClientHttp(final String targetUri, final long sizeLimit,
            final Duration requestTimeout, final GitHubTokenProvider provider,
            final TarballHttpReader reader, final boolean allowInsecureHttp) {
        if (sizeLimit <= 0) {
            throw new IllegalArgumentException("sizeLimit must be positive");
        }
        this.baseUri = GitHubRefUri.baseUrl(targetUri, allowInsecureHttp);
        this.maxTarballBytes = sizeLimit;
        Objects.requireNonNull(requestTimeout, "requestTimeout");
        this.tokenProvider = Objects.requireNonNull(provider, "provider");
        this.httpReader = reader != null ? reader
                : new GitHubHttpReader(requestTimeout, sizeLimit);
    }

    @Override
    public byte[] fetchTarball(final RepoRef ref) {
        return fetchTarball(ref, null);
    }

    @Override
    public byte[] fetchTarball(final RepoRef ref, final UUID organizationId) {
        final Response response;
        try {
            GitHubRefUri.requirePlainRef(ref);
            final String token = tokenProvider.tokenFor(organizationId, ref.repo());
            if (token == null || token.isBlank()) {
                throw new PermanentDownloadException("GitHub credential missing for " + ref);
            }
            final URI uri = GitHubRefUri.tarballOf(baseUri, ref);
            response = httpReader.read(uri, token);
        } catch (final IllegalArgumentException ex) {
            throw new PermanentDownloadException("invalid repository ref: " + ref, ex);
        } catch (final IOException ex) {
            throw new TransientDownloadException("GitHub cannot be reached now: " + ref, ex);
        } catch (final InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new TransientDownloadException("interrupted while downloading " + ref, ex);
        }
        return classify(response, ref);
    }

    /**
     * Maps the HTTP status code, headers and body size to bytes or to a failure.
     *
     * @param response the raw response
     * @param ref the requested repo and sha
     * @return the tarball bytes when the download succeeded
     */
    private byte[] classify(final Response response, final RepoRef ref) {
        final int status = response.statusCode();
        if (status >= HTTP_OK && status < HTTP_MULTIPLE_CHOICES) {
            if (response.body().length == 0) {
                throw new PermanentDownloadException("GitHub returned an empty tarball for " + ref);
            }
            if (response.body().length > maxTarballBytes) {
                throw new TarballTooLargeDownloadException(
                        "tarball exceeds the configured limit of " + maxTarballBytes
                                + " bytes for " + ref);
            }
            return response.body();
        }
        if (status == HTTP_TOO_MANY_REQUESTS || status >= HTTP_SERVER_ERROR
                || isSecondaryRateLimited(response)) {
            throw new TransientDownloadException(
                    "GitHub returned HTTP " + status + " for " + ref,
                    status, retryAfterSecondsOf(response));
        }
        throw new PermanentDownloadException(
                "GitHub returned HTTP " + status + " for " + ref);
    }

    private static boolean isSecondaryRateLimited(final Response response) {
        return hasHeader(response.headers(), "retry-after")
                || "0".equalsIgnoreCase(headerValue(response.headers(), "x-ratelimit-remaining"));
    }

    /**
     * @param response the raw response
     * @return the Retry-After wait in seconds, or null when absent or unparsable
     */
    private static Long retryAfterSecondsOf(final Response response) {
        final String value = headerValue(response.headers(), "retry-after");
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return Long.valueOf(value.trim());
        } catch (final NumberFormatException ignored) {
            return null;
        }
    }

    private static boolean hasHeader(final Map<String, List<String>> headers, final String name) {
        final String value = headerValue(headers, name);
        return value != null && !value.isBlank();
    }

    private static String headerValue(final Map<String, List<String>> headers, final String name) {
        for (final Map.Entry<String, List<String>> entry : headers.entrySet()) {
            if (entry.getKey().equalsIgnoreCase(name)
                    && entry.getValue() != null && !entry.getValue().isEmpty()) {
                return entry.getValue().get(0);
            }
        }
        return null;
    }

    /**
     * Raw result of an HTTP fetch, with the response headers for rate-limit and
     * retry signals.
     *
     * @param statusCode the HTTP status code
     * @param body the response body
     * @param headers the response headers
     */
    public record Response(int statusCode, byte[] body, Map<String, List<String>> headers) {

        /**
         * @param code the HTTP status code
         * @param payload the response body
         */
        public Response(final int code, final byte[] payload) {
            this(code, payload, Map.of());
        }
    }

    /** Strategy that performs the raw HTTP fetch. */
    @FunctionalInterface
    public interface TarballHttpReader {

        /**
         * @param uri the tarball URL
         * @param bearerToken the Bearer token
         * @return the raw response
         * @throws IOException when the network fails
         * @throws InterruptedException when the thread is interrupted
         */
        Response read(URI uri, String bearerToken) throws IOException, InterruptedException;
    }

    /** Signals that the download exceeded the configured maximum size. */
    public static final class TarballTooLargeException extends IOException {

        private static final long serialVersionUID = 1L;

        /**
         * @param message the failure detail
         */
        public TarballTooLargeException(final String message) {
            super(message);
        }
    }
}
