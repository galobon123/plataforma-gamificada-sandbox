package ar.edu.utn.frc.tup.p4.grading.adapter.jenkins;

import ar.edu.utn.frc.tup.p4.grading.domain.JenkinsEndpoint;
import ar.edu.utn.frc.tup.p4.grading.domain.port.DispatchInProgressException;
import ar.edu.utn.frc.tup.p4.grading.domain.port.PermanentDispatchException;
import ar.edu.utn.frc.tup.p4.grading.domain.port.TransientDispatchException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Optional;

/**
 * Authenticated calls to Jenkins and the bounded wait on a queue item.
 * The Authorization header is never logged, put in a URL or an exception.
 */
public final class JenkinsHttp {

    /** Logger. */
    private static final Logger LOG = LoggerFactory.getLogger(JenkinsHttp.class);
    /** Status of a readable queue item. */
    private static final int HTTP_OK = 200;
    /** Status of a queue item Jenkins already forgot. */
    private static final int HTTP_NOT_FOUND = 404;

    /** Http client. */
    private final HttpClient httpClient;
    /** HTTP timeouts and queue waits. */
    private final JenkinsTimeouts waits;
    /** Time source and pause of the queue waits. */
    private final QueueClock time;

    /**
     * @param client http client
     * @param timeouts HTTP timeouts and queue waits
     * @param queueClock time source and pause of the queue waits
     */
    public JenkinsHttp(final HttpClient client, final JenkinsTimeouts timeouts, final QueueClock queueClock) {
        this.httpClient = client;
        this.waits = timeouts;
        this.time = queueClock;
    }

    // Blocks for at most queue-wait plus one HTTP call. A cancelled item, or
    // one older than max-queue-age, is permanent; still waiting is transient.
    /**
     * Reads the queue item until it has a build.
     * @param jobId grading job, for the messages
     * @param itemUrl URL of the queue item JSON
     * @param queuedAt when the item was requested
     * @param endpoint Jenkins of the item
     * @return the build number, empty when Jenkins already forgot the item
     */
    Optional<Integer> waitForBuild(final long jobId, final String itemUrl, final Instant queuedAt,
                                   final JenkinsEndpoint endpoint) {
        final HttpRequest read = request(itemUrl, endpoint).GET().build();
        final Instant deadline = now().plus(waits.queueWait());
        Integer build;
        Duration left = Duration.ZERO;
        do {
            if (left.isPositive()) {
                pause(left.compareTo(waits.queuePollInterval()) < 0 ? left : waits.queuePollInterval());
            }
            final HttpResponse<String> response = send(read);
            if (response.statusCode() == HTTP_NOT_FOUND) {
                LOG.warn("GradingJob {}: Jenkins no longer knows its queue item, binding by token only", jobId);
                return Optional.empty();
            }
            if (response.statusCode() != HTTP_OK) {
                throw JenkinsResponses.rejection(response.statusCode());
            }
            build = JenkinsResponses.buildNumberOf(response.body(), jobId);
            left = Duration.between(now(), deadline);
        } while (build == null && left.isPositive());
        if (build != null) {
            return Optional.of(build);
        }
        if (Duration.between(queuedAt, now()).compareTo(waits.maxQueueAge()) > 0) {
            throw new PermanentDispatchException("GradingJob " + jobId + " waited in the Jenkins queue longer than "
                    + waits.maxQueueAge());
        }
        throw new DispatchInProgressException("GradingJob " + jobId + " is still waiting in the Jenkins queue",
                waits.queuePollInterval());
    }

    /**
     * @param url Jenkins URL
     * @param endpoint Jenkins the URL belongs to, for the credentials
     * @return a request with the credentials and the request timeout
     */
    HttpRequest.Builder request(final String url, final JenkinsEndpoint endpoint) {
        final URI uri;
        try {
            uri = URI.create(url);
        } catch (IllegalArgumentException e) {
            throw new PermanentDispatchException("Invalid Jenkins URL", e);
        }
        return HttpRequest.newBuilder().uri(uri).timeout(waits.requestTimeout())
                .header("Authorization", "Basic " + Base64.getEncoder().encodeToString(
                        (endpoint.user() + ":" + endpoint.apiToken()).getBytes(StandardCharsets.UTF_8)));
    }

    /**
     * @param request request to send
     * @return the answer; a network failure or an interruption is transient
     */
    HttpResponse<String> send(final HttpRequest request) {
        try {
            return httpClient.send(request, HttpResponse.BodyHandlers.ofString());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new TransientDispatchException("Jenkins call interrupted", e);
        } catch (IOException e) {
            throw new TransientDispatchException(
                    "Jenkins call failed with a network error: " + e.getClass().getSimpleName(), e);
        }
    }

    private Instant now() {
        return time.clock().instant();
    }

    private void pause(final Duration duration) {
        try {
            time.sleep(duration);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new TransientDispatchException("Jenkins queue wait interrupted", e);
        }
    }

    /** Time of the queue waits; tests pause by moving their clock instead of sleeping. */
    @FunctionalInterface
    public interface QueueClock {
        /** @return the time source */
        Clock clock();

        /**
         * @param duration how long to pause the calling thread
         * @throws InterruptedException when the thread is interrupted
         */
        default void sleep(Duration duration) throws InterruptedException {
            Thread.sleep(duration);
        }
    }
}
