package ar.edu.utn.frc.tup.p4.agent.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.URI;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** The agent receives only the job id and the API base URL (HU-3.2-T1). */
class AgentConfigTest {

    private static final String JOB = "GRADER_JOB_ID";
    private static final String URL = "GRADER_API_BASE_URL";
    private static final String GOOD_URL = "https://gw.example.org/api/sandbox/public";

    private static AgentConfig load(String jobId, String url) throws AgentConfigException {
        Map<String, String> env = new HashMap<>();
        env.put(JOB, jobId);
        env.put(URL, url);
        return AgentConfig.fromEnvironment(env::get);
    }

    private static void assertRejected(String jobId, String url, String variable) {
        assertThatThrownBy(() -> load(jobId, url))
                .isInstanceOf(AgentConfigException.class)
                .hasMessageContaining(variable);
    }

    @Test
    void readsBothValues() throws Exception {
        AgentConfig config = load("job-42_A", GOOD_URL);

        assertThat(config.jobId()).isEqualTo("job-42_A");
        assertThat(config.apiBaseUrl()).isEqualTo(URI.create(GOOD_URL));
    }

    @Test
    void missingJobIdNamesTheVariable() {
        assertRejected(null, GOOD_URL, JOB);
    }

    @Test
    void missingBaseUrlNamesTheVariable() {
        assertRejected("job1", null, URL);
    }

    @Test
    void blankValuesAreMissing() {
        assertRejected("   ", GOOD_URL, JOB);
        assertRejected("job1", " ", URL);
    }

    @ParameterizedTest
    @ValueSource(strings = {"a/b", "..", "a b", "job?x=1", "job#1", "jöb", "a%2Fb", "x\ny"})
    void jobIdWithUnsafeCharactersIsRejected(String jobId) {
        assertRejected(jobId, GOOD_URL, JOB);
    }

    @Test
    void jobIdLongerThan64IsRejectedAndExactly64Accepted() throws Exception {
        assertRejected("a".repeat(65), GOOD_URL, JOB);
        assertThat(load("a".repeat(64), GOOD_URL).jobId()).hasSize(64);
    }

    @Test
    void theMessageNeverEchoesAHostileValue() {
        String hostile = "x".repeat(500) + "/";

        assertThatThrownBy(() -> load(hostile, GOOD_URL)).hasMessageNotContaining("xxxx");
    }

    @Test
    void httpOnANonLoopbackHostIsRejected() {
        assertRejected("job1", "http://gw.example.org/api", URL);
    }

    @ParameterizedTest
    @ValueSource(strings = {"http://localhost:8080/api", "http://127.0.0.1:9000", "http://[::1]:9000/api",
        "http://LOCALHOST/api"})
    void httpOnLoopbackIsAccepted(String url) throws Exception {
        assertThat(load("job1", url).apiBaseUrl().getScheme()).isEqualTo("http");
    }

    @ParameterizedTest
    @ValueSource(strings = {"gw.example.org/api", "/api/sandbox", "ftp://gw.example.org/api", "https://",
        "https:opaque", "https://exa mple.org", "mailto:a@b.c"})
    void nonAbsoluteOrNonHttpUrlsAreRejected(String url) {
        assertRejected("job1", url, URL);
    }

    @ParameterizedTest
    @ValueSource(strings = {"https://user:pw@gw.example.org/api", "https://user@gw.example.org/api",
        "https://gw.example.org/api?x=1", "https://gw.example.org/api?", "https://gw.example.org/api#frag"})
    void userInfoQueryAndFragmentAreRejected(String url) {
        assertRejected("job1", url, URL);
    }

    @Test
    void userInfoIsNotEchoedInTheMessage() {
        assertThatThrownBy(() -> load("job1", "https://user:s3cret@gw.example.org"))
                .hasMessageNotContaining("s3cret");
    }

    @ParameterizedTest
    @ValueSource(strings = {"https://gw.example.org/api/", "https://gw.example.org/api///"})
    void trailingSlashIsStripped(String url) throws Exception {
        assertThat(load("job1", url).apiBaseUrl()).hasToString("https://gw.example.org/api");
    }

    @Test
    void surroundingWhitespaceIsIgnored() throws Exception {
        AgentConfig config = load(" job1 ", " " + GOOD_URL + " ");

        assertThat(config.jobId()).isEqualTo("job1");
        assertThat(config.apiBaseUrl()).hasToString(GOOD_URL);
    }
}
