package ar.edu.utn.frc.tup.p4.grading.adapter.jenkins;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class JenkinsPropertiesTest {

    private static final String TOKEN = "s3cr3t-api-token";

    private static JenkinsProperties props(final String baseUrl, final String jobName, final String user,
                                           final String token, final boolean insecure) {
        return new JenkinsProperties(baseUrl, jobName, user, token, insecure);
    }

    private static JenkinsProperties valid() {
        return props("https://jenkins.example", "grade", "bot", TOKEN, false);
    }

    @Test
    void enabledWithEverythingValidIsAccepted() {
        assertThat(valid().baseUrl()).isEqualTo("https://jenkins.example");
    }

    @Test
    void aTrailingSlashOfTheBaseUrlIsDropped() {
        assertThat(props("https://jenkins.example/ci/", "grade", "bot", TOKEN, false).baseUrl())
                .isEqualTo("https://jenkins.example/ci");
    }

    @Test
    void everyTrailingSlashOfTheBaseUrlIsDropped() {
        assertThat(props("https://jenkins.example/ci///", "grade", "bot", TOKEN, false).baseUrl())
                .isEqualTo("https://jenkins.example/ci");
    }

    @Test
    void aHostWithAnUnderscoreIsAccepted() {
        assertThat(props("http://jenkins_master:8080", "grade", "bot", TOKEN, true).baseUrl())
                .isEqualTo("http://jenkins_master:8080");
    }

    @ParameterizedTest
    @ValueSource(strings = {"https://j.example/ci?x=1", "https://j.example/ci#frag", "https://j.example?"})
    void aBaseUrlWithQueryOrFragmentIsRejected(final String url) {
        assertThatThrownBy(() -> props(url, "grade", "bot", TOKEN, false))
                .hasMessageContaining("app.jenkins.base-url").hasMessageContaining("query");
    }

    @Test
    void anInvalidUrlStatesTheRealCause() {
        assertThatThrownBy(() -> props("https:/ci", "grade", "bot", TOKEN, false))
                .hasMessageContaining("app.jenkins.base-url").hasMessageContaining("must have a host");
    }

    @Test
    void enabledWithoutBaseUrlFailsNamingTheProperty() {
        assertThatThrownBy(() -> props(" ", "grade", "bot", TOKEN, false))
                .hasMessageContaining("app.jenkins.base-url");
    }

    @Test
    void enabledWithoutUserFailsNamingTheProperty() {
        assertThatThrownBy(() -> props("https://j", "grade", "", TOKEN, false))
                .hasMessageContaining("app.jenkins.user");
    }

    @Test
    void aUserWithAColonIsRejectedBecauseItBreaksBasicAuth() {
        assertThatThrownBy(() -> props("https://j", "grade", "bot:admin", TOKEN, false))
                .hasMessageContaining("app.jenkins.user")
                .hasMessageContaining("colon")
                .hasMessageNotContaining(TOKEN);
    }

    @Test
    void enabledWithoutApiTokenFailsNamingThePropertyButNotTheValue() {
        assertThatThrownBy(() -> props("https://j", "grade", "bot", null, false))
                .hasMessageContaining("app.jenkins.api-token");
    }

    @Test
    void plainHttpIsRejectedUnlessAllowed() {
        assertThatThrownBy(() -> props("http://j:8080", "grade", "bot", TOKEN, false))
                .hasMessageContaining("app.jenkins.allow-insecure-http");
        assertThatCode(() -> props("http://j:8080", "grade", "bot", TOKEN, true)).doesNotThrowAnyException();
    }

    @ParameterizedTest
    @ValueSource(strings = {"ftp://j", "not a url", "https://", "//j"})
    void aBaseUrlThatIsNotHttpIsRejected(final String url) {
        assertThatThrownBy(() -> props(url, "grade", "bot", TOKEN, true))
                .hasMessageContaining("app.jenkins.base-url");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "a b", "../x", "a//b", "/a", "a/", "a?x=1", "a%2Fb"})
    void aMalformedJobNameIsRejected(final String name) {
        assertThatThrownBy(() -> props("https://j", name, "bot", TOKEN, false))
                .hasMessageContaining("app.jenkins.job-name");
    }

    @ParameterizedTest
    @ValueSource(strings = {"grade", "folder/grade", "a.b_c-d/e"})
    void aValidJobNameIsAccepted(final String name) {
        assertThat(props("https://j", name, "bot", TOKEN, false).jobName()).isEqualTo(name);
    }

    @Test
    void theWholeJobNameIsCappedAtSixtyCharacters() {
        final String sixty = "a".repeat(60);
        assertThatCode(() -> props("https://j", sixty, "bot", TOKEN, false)).doesNotThrowAnyException();
        assertThatThrownBy(() -> props("https://j", sixty + "/b", "bot", TOKEN, false))
                .hasMessageContaining("app.jenkins.job-name");
    }

    @Test
    void nonPositiveTimeoutsAreRejected() {
        final Duration one = Duration.ofSeconds(1);
        assertThatThrownBy(() -> new JenkinsTimeouts(Duration.ZERO, one, one, one, one))
                .hasMessageContaining("app.jenkins.connect-timeout");
        assertThatThrownBy(() -> new JenkinsTimeouts(one, Duration.ofSeconds(-1), one, one, one))
                .hasMessageContaining("app.jenkins.request-timeout");
        assertThatThrownBy(() -> new JenkinsTimeouts(one, one, Duration.ZERO, one, one))
                .hasMessageContaining("app.jenkins.queue-wait");
        assertThatThrownBy(() -> new JenkinsTimeouts(one, one, one, null, one))
                .hasMessageContaining("app.jenkins.queue-poll-interval");
        assertThatThrownBy(() -> new JenkinsTimeouts(one, one, one, one, Duration.ofMinutes(-3)))
                .hasMessageContaining("app.jenkins.max-queue-age");
        assertThatCode(() -> new JenkinsTimeouts(Duration.ofSeconds(5), Duration.ofSeconds(10),
                Duration.ofSeconds(3), Duration.ofMillis(500), Duration.ofMinutes(3))).doesNotThrowAnyException();
    }

    @Test
    void toStringNeverContainsTheToken() {
        assertThat(valid().toString()).doesNotContain(TOKEN).contains("bot");
    }
}
