package ar.edu.utn.frc.tup.p4.agent;

import ar.edu.utn.frc.tup.p4.agent.api.ApiException;
import ar.edu.utn.frc.tup.p4.agent.api.GradingApi;
import ar.edu.utn.frc.tup.p4.agent.manifest.JobManifest;
import java.time.Duration;

/**
 * Posts the real result, again after a transient failure. The api takes a repeated
 * result of the same run as a no-op, so repeating the POST is safe; only when the
 * retries run out does the flow replace the result with an INFRA_ERROR.
 */
final class ResultPublisher {

    /** Talks to the grading API. */
    private final GradingApi api;
    /** Waits between two tries. */
    private final GradingFlow.Pause pause;
    /** Deadline of each try. */
    private final Duration attemptDeadline;

    ResultPublisher(GradingApi gradingApi, GradingFlow.Pause wait, Duration deadline) {
        this.api = gradingApi;
        this.pause = wait;
        this.attemptDeadline = deadline;
    }

    /**
     * Posts the body, retrying only transient failures.
     *
     * @param manifest the manifest of the job
     * @param body     the result JSON
     * @throws ApiException the last failure, when it is not transient or the tries ran out
     */
    void publish(JobManifest manifest, byte[] body) throws ApiException {
        Duration backoff = GradingFlow.RESULT_RETRY_PAUSE;
        for (int attempt = 1; ; attempt++) {
            try {
                // Only the real result is bounded; the fallback keeps the client's own deadline.
                api.withDeadline(attemptDeadline).publishResult(manifest, body);
                return;
            } catch (ApiException e) {
                if (attempt >= GradingFlow.RESULT_ATTEMPTS || !e.isTransient()
                        || Thread.currentThread().isInterrupted() || !waitBeforeRetry(e, backoff)) {
                    throw e;
                }
            }
            backoff = backoff.multipliedBy(2);
        }
    }

    // Waits the backoff, or what Retry-After asked if longer, never past the cap.
    // Returns false when the wait was interrupted: the flag is set again and the caller gives up.
    private boolean waitBeforeRetry(ApiException failure, Duration backoff) {
        Duration asked = failure.retryAfter().orElse(Duration.ZERO);
        Duration wait = asked.compareTo(backoff) > 0 ? asked : backoff;
        try {
            pause.of(wait.compareTo(GradingFlow.RESULT_RETRY_MAX_PAUSE) > 0 ? GradingFlow.RESULT_RETRY_MAX_PAUSE : wait);
            return true;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return false;
        }
    }
}
