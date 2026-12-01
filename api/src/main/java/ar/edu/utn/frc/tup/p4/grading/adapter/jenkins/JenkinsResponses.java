package ar.edu.utn.frc.tup.p4.grading.adapter.jenkins;

import ar.edu.utn.frc.tup.p4.grading.domain.port.PermanentDispatchException;
import ar.edu.utn.frc.tup.p4.grading.domain.port.TransientDispatchException;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.net.http.HttpResponse;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Reads what Jenkins answers: the queue item, its build and the failure class.
 */
final class JenkinsResponses {

    /** Queue item URL in the Location header. */
    private static final Pattern QUEUE_ITEM = Pattern.compile("/queue/item/(\\d{1,18})/?$");
    /** Statuses that no retry can fix. */
    private static final Set<Integer> PERMANENT = Set.of(400, 401, 403, 404);
    /** Reads the queue item JSON. */
    private static final ObjectMapper JSON = new ObjectMapper();
    /** Too many requests. */
    private static final int HTTP_TOO_MANY = 429;
    /** First server error. */
    private static final int HTTP_SERVER_ERROR = 500;

    private JenkinsResponses() {
    }

    static RuntimeException rejection(final int status) {
        if (PERMANENT.contains(status)) {
            return new PermanentDispatchException("Jenkins rejected the dispatch with " + status);
        }
        if (status == HTTP_TOO_MANY || status >= HTTP_SERVER_ERROR) {
            return new TransientDispatchException("Jenkins could not take the dispatch now: " + status);
        }
        return new PermanentDispatchException("Jenkins answered the dispatch with unexpected status " + status);
    }

    static String jobPath(final String jobName) {
        return "/job/" + jobName.replace("/", "/job/");
    }

    static long queueItemOf(final HttpResponse<String> response, final long jobId) {
        final Matcher matcher = response.headers().firstValue("Location")
                .map(QUEUE_ITEM::matcher).filter(Matcher::find)
                .orElseThrow(() -> new PermanentDispatchException(
                        "Jenkins created GradingJob " + jobId + " without a valid queue item Location"));
        return Long.parseLong(matcher.group(1));
    }

    /**
     * @param body JSON of {@code /queue/item/{id}/api/json}
     * @param jobId grading job, for the messages
     * @return the build number, null while the item still waits
     */
    static Integer buildNumberOf(final String body, final long jobId) {
        final JsonNode item;
        try {
            item = JSON.readTree(body == null ? "" : body);
        } catch (JsonProcessingException e) {
            throw new TransientDispatchException("Jenkins answered an unreadable queue item for GradingJob " + jobId, e);
        }
        if (item.path("cancelled").asBoolean(false)) {
            throw new PermanentDispatchException("The Jenkins queue item of GradingJob " + jobId + " was cancelled");
        }
        final JsonNode number = item.path("executable").path("number");
        return number.canConvertToInt() ? number.intValue() : null;
    }
}
