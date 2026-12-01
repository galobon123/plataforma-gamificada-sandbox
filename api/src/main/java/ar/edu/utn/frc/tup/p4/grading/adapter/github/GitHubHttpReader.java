package ar.edu.utn.frc.tup.p4.grading.adapter.github;

import ar.edu.utn.frc.tup.p4.grading.adapter.github.GitHubContentsClientHttp.Response;
import ar.edu.utn.frc.tup.p4.grading.adapter.github.GitHubContentsClientHttp.TarballHttpReader;
import ar.edu.utn.frc.tup.p4.grading.adapter.github.GitHubContentsClientHttp.TarballTooLargeException;
import ar.edu.utn.frc.tup.p4.grading.domain.port.PermanentDownloadException;
import ar.edu.utn.frc.tup.p4.grading.domain.port.TarballTooLargeDownloadException;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodySubscriber;
import java.time.Duration;
import java.util.OptionalLong;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Function;
import javax.net.ssl.SSLException;

/**
 * Asynchronous tarball reader with a wall-clock timeout that covers the whole
 * download, body included (the {@code HttpRequest} timeout alone stops at the
 * headers), and a body strategy that aborts oversized exchanges.
 */
final class GitHubHttpReader implements TarballHttpReader {

    /** Redirect status codes. */
    private static final java.util.Set<Integer> REDIRECT_CODES = java.util.Set.of(301, 302, 303, 307, 308);

    /** Most redirects followed before the download is given up as permanent. */
    private static final int MAX_REDIRECTS = 3;

    /** Default port of the {@code https} scheme. */
    private static final int HTTPS_PORT = 443;

    /** Default port of the {@code http} scheme. */
    private static final int HTTP_PORT = 80;

    /**
     * Shared client. Redirects are followed by hand, so the token only goes to
     * the host of the original request.
     */
    private final HttpClient httpClient;

    /** Wall-clock timeout that covers the whole download, body included. */
    private final Duration timeout;

    /** Largest accepted tarball, in bytes. */
    private final long maxTarballBytes;

    /**
     * @param requestTimeout the timeout of the whole download
     * @param sizeLimit the largest tarball accepted, in bytes
     */
    GitHubHttpReader(final Duration requestTimeout, final long sizeLimit) {
        this.timeout = requestTimeout;
        this.maxTarballBytes = sizeLimit;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(requestTimeout)
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
    }

    @Override
    @SuppressWarnings("PMD.PreserveStackTrace")
    public Response read(final URI uri, final String bearerToken)
            throws IOException, InterruptedException {
        final Function<URI, HttpRequest> requestTo = target -> requestFor(target, uri, bearerToken);
        final CompletableFuture<HttpResponse<byte[]>> staged =
                this.httpClient.sendAsync(requestTo.apply(uri), this::subscriberFor)
                .thenCompose(resp -> followRedirects(resp, requestTo, MAX_REDIRECTS));
        final HttpResponse<byte[]> response;
        try {
            response = staged.get(this.timeout.toMillis(), TimeUnit.MILLISECONDS);
        } catch (final TimeoutException ex) {
            staged.cancel(true);
            throw new IOException("GitHub timed out while serving the tarball: " + uri, ex);
        } catch (final InterruptedException ex) {
            staged.cancel(true);
            Thread.currentThread().interrupt();
            throw ex;
        } catch (final CancellationException ex) {
            throw new IOException("GitHub download was canceled: " + uri, ex);
        } catch (final ExecutionException ex) {
            throw translateExecutionException(ex, uri);
        }
        return new Response(response.statusCode(), response.body(), response.headers().map());
    }


    /**
     * @param target the URI of this hop
     * @param origin the URI of the original request
     * @param bearerToken the GitHub token
     * @return the request of the hop
     */
    private HttpRequest requestFor(final URI target, final URI origin, final String bearerToken) {
        final HttpRequest.Builder builder = HttpRequest.newBuilder()
                .uri(target)
                .timeout(this.timeout)
                .GET();
        // Only a hop to the API host keeps the token and the API media type;
        // any other host (codeload) gets neither, so the token never leaves it.
        if (sameOrigin(target, origin)) {
            builder.header("Authorization", "Bearer " + bearerToken)
                    .header("Accept", "application/vnd.github+json");
        } else {
            builder.header("Accept", "application/octet-stream");
        }
        return builder.build();
    }

    /**
     * @param resp the response of the current hop
     * @param nextRequest builds the request of the next hop from its URI
     * @param hopsLeft how many more redirects may be followed
     * @return the response that ends the chain
     */
    private CompletableFuture<HttpResponse<byte[]>> followRedirects(final HttpResponse<byte[]> resp,
            final Function<URI, HttpRequest> nextRequest, final int hopsLeft) {
        final String location = resp.headers().firstValue("Location").orElse(null);
        if (!REDIRECT_CODES.contains(resp.statusCode()) || location == null) {
            return CompletableFuture.completedFuture(resp);
        }
        if (hopsLeft == 0) {
            throw new PermanentDownloadException("GitHub sent too many redirects (more than "
                    + MAX_REDIRECTS + ") for the tarball, the last one from: " + resp.uri());
        }
        // Resolved against the hop that sent it, so a relative Location works.
        final URI target = resp.uri().resolve(location);
        return this.httpClient.sendAsync(nextRequest.apply(target), this::subscriberFor)
                .thenCompose(next -> followRedirects(next, nextRequest, hopsLeft - 1));
    }

    /**
     * @param first a URI
     * @param second another URI
     * @return whether both share scheme, host and port (default ports included)
     */
    private static boolean sameOrigin(final URI first, final URI second) {
        return first.getScheme() != null && first.getScheme().equalsIgnoreCase(second.getScheme())
                && first.getHost() != null && first.getHost().equalsIgnoreCase(second.getHost())
                && portOf(first) == portOf(second);
    }

    /**
     * @param uri a URI
     * @return its explicit port, or the default port of its scheme
     */
    private static int portOf(final URI uri) {
        if (uri.getPort() != -1) {
            return uri.getPort();
        }
        return "https".equalsIgnoreCase(uri.getScheme()) ? HTTPS_PORT : HTTP_PORT;
    }

    @SuppressWarnings("PMD.PreserveStackTrace")
    private IOException translateExecutionException(final ExecutionException ex, final URI uri) {
        final Throwable cause = rootCause(ex);
        if (cause instanceof Error) {
            throw (Error) cause;
        }
        if (cause instanceof PermanentDownloadException permanent) {
            throw permanent;
        }
        if (cause instanceof TarballTooLargeException) {
            throw new TarballTooLargeDownloadException(
                    "tarball exceeds the configured limit: " + uri, ex);
        }
        if (cause instanceof IllegalArgumentException
                || cause instanceof SSLException) {
            throw new PermanentDownloadException(
                    "GitHub rejected the tarball request: " + uri, ex);
        }
        return new IOException(
                "GitHub threw an error while serving the tarball: " + uri, ex);
    }

    /**
     * @param raw the execution failure
     * @return the actual cause, unwrapping the async completion wrapper
     */
    private static Throwable rootCause(final ExecutionException raw) {
        final Throwable cause = raw.getCause();
        return cause instanceof CompletionException ? cause.getCause() : cause;
    }

    /**
     * @param responseInfo the response headers available so far
     * @return the capped subscriber strategy for the response
     */
    private BodySubscriber<byte[]> subscriberFor(final HttpResponse.ResponseInfo responseInfo) {
        final OptionalLong declared = responseInfo.headers().firstValueAsLong("Content-Length");
        if (declared.isPresent() && declared.getAsLong() > maxTarballBytes) {
            return new SizeCappedBodySubscriber(maxTarballBytes,
                    new TarballTooLargeException("Content-Length "
                            + declared.getAsLong() + " exceeds the limit of "
                            + maxTarballBytes + " bytes"));
        }
        return new SizeCappedBodySubscriber(maxTarballBytes, null);
    }
}

