package ar.edu.utn.frc.tup.p4.grading.adapter.github;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import java.net.http.HttpHeaders;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * What the adapter reads out of a GitHub response: the run id it will later cancel
 * and the signals that tell a rate limit from a plain refusal.
 */
@ExtendWith(OutputCaptureExtension.class)
class GitHubActionsHttpTest {

    private final GitHubActionsHttp http = new GitHubActionsHttp("https://api.github.com", false);

    @Test
    void parseRunId_readsTheNumericRunIdGitHubSends() {
        assertThat(http.parseRunId("{\"workflow_run_id\": 1234567890123}")).isEqualTo("1234567890123");
    }

    @Test
    void parseRunId_readsADigitsOnlyStringRunId() {
        assertThat(http.parseRunId("{\"workflow_run_id\": \"4242\"}")).isEqualTo("4242");
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "{\"workflow_run_id\": null}",
        "{\"workflow_run_id\": {}}",
        "{\"workflow_run_id\": []}",
        "{\"workflow_run_id\": true}",
        "{\"workflow_run_id\": \"\"}",
        "{\"workflow_run_id\": \"  \"}",
        "{\"workflow_run_id\": \"run-7\"}",
        "{\"workflow_run_id\": \"12/../../x\"}",
        "{\"workflow_run_id\": 1.5}",
        "{\"workflow_run_id\": -3}",
        "{\"workflow_run_id\": 0}",
        "{\"workflow_run_id\": \"007\"}"
    })
    void parseRunId_neverTurnsAnUnusableValueIntoARunId(final String body) {
        // A made-up id would be recorded and then cancelled against /runs/<garbage>/cancel.
        assertThat(http.parseRunId(body)).isNull();
    }

    @Test
    void parseRunId_warnsWhenTheRunIdIsPresentButUnusable(final CapturedOutput output) {
        assertThat(http.parseRunId("{\"workflow_run_id\": \"12/../../x\"}")).isNull();

        assertThat(output.getAll()).contains("not a positive whole number").doesNotContain("12/../../x");
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", "   ", "{}", "[]", "42", "null", "{\"id\": 5}"})
    void parseRunId_returnsNullWhenThereIsNoRunIdToRead(final String body) {
        assertThat(http.parseRunId(body)).isNull();
    }

    @Test
    void parseRunId_warnsAndReturnsNullOnAMalformedBody(final CapturedOutput output) {
        assertThat(http.parseRunId("{\"workflow_run_id\": 12")).isNull();

        assertThat(output.getAll()).contains("Failed to parse workflow_run_id");
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "30", " 120 ", "9223372036854775807"})
    void retryAfterSeconds_readsAWholeNumberOfSeconds(final String header) {
        assertThat(http.retryAfterSeconds(responseWith("retry-after", header)))
                .isEqualTo(Long.parseLong(header.trim()));
    }

    @ParameterizedTest
    @ValueSource(strings = {"-1", "abc", "1.5", "Wed, 21 Oct 2026 07:28:00 GMT", "9223372036854775808", "", "  "})
    void retryAfterSeconds_ignoresWhatIsNotAWaitInSeconds(final String header) {
        assertThat(http.retryAfterSeconds(responseWith("retry-after", header))).isNull();
    }

    @Test
    void retryAfterSeconds_isNullWithoutTheHeaderOrWithoutAnyHeaders() {
        assertThat(http.retryAfterSeconds(responseWith("x-other", "1"))).isNull();
        assertThat(http.retryAfterSeconds(responseWithoutHeaders())).isNull();
    }

    @Test
    void isSecondaryRateLimited_whenRetryAfterIsPresentEvenWithQuotaLeft() {
        final HttpResponse<String> response = responseWith(
                Map.of("retry-after", List.of("60"), "x-ratelimit-remaining", List.of("4999")));

        assertThat(http.isSecondaryRateLimited(response)).isTrue();
    }

    @Test
    void isSecondaryRateLimited_whenTheQuotaIsDepletedWithoutRetryAfter() {
        assertThat(http.isSecondaryRateLimited(responseWith("x-ratelimit-remaining", "0"))).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"1", "4999", "00", "-1", "unknown"})
    void isSecondaryRateLimited_isFalseWhileTheQuotaIsNotZero(final String remaining) {
        assertThat(http.isSecondaryRateLimited(responseWith("x-ratelimit-remaining", remaining))).isFalse();
    }

    @Test
    void isSecondaryRateLimited_ignoresABlankRetryAfter() {
        assertThat(http.isSecondaryRateLimited(responseWith("retry-after", "  "))).isFalse();
    }

    @Test
    void isSecondaryRateLimited_isFalseWithoutAnySignalOrHeaders() {
        assertThat(http.isSecondaryRateLimited(responseWith(Map.of()))).isFalse();
        assertThat(http.isSecondaryRateLimited(responseWithoutHeaders())).isFalse();
    }

    private static HttpResponse<String> responseWith(final String name, final String value) {
        return responseWith(Map.of(name, List.of(value)));
    }

    @SuppressWarnings("unchecked")
    private static HttpResponse<String> responseWith(final Map<String, List<String>> headers) {
        final HttpResponse<String> response = mock(HttpResponse.class);
        when(response.headers()).thenReturn(HttpHeaders.of(headers, (k, v) -> true));
        return response;
    }

    @SuppressWarnings("unchecked")
    private static HttpResponse<String> responseWithoutHeaders() {
        final HttpResponse<String> response = mock(HttpResponse.class);
        when(response.headers()).thenReturn(null);
        return response;
    }
}
