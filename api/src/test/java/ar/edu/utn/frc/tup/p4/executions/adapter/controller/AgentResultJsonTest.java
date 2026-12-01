package ar.edu.utn.frc.tup.p4.executions.adapter.controller;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Issue 385: the tests a suite discovered but never ran travel as {@code NOT_RUN}, so the student
 * can tell "this test does not exist" from "this test never ran because the suite died". The score
 * already counts them as not run; this is how the response says it.
 */
class AgentResultJsonTest {

    /** A suite that timed out: it discovered two tests and only one of them ran. */
    private static final String TIMED_OUT_SUITE = """
            {"status":"COMPLETED","compilation":{"status":"OK"},
             "suites":[{"id":"bordes","status":"TIMEOUT","discovered":[
               {"class_name":"ej4.EdgeTest","method_name":"nullInput"},
               {"class_name":"ej4.EdgeTest","method_name":"emptyInput"}]}],
             "tests":[{"suite":"bordes","class_name":"ej4.EdgeTest","method_name":"nullInput",
                       "tags":["edge"],"status":"FAILED"}]}
            """;

    @Test
    void aTimedOutSuitePublishesTheDiscoveredTestsThatNeverRanAsNotRun() {
        final List<TestResponse> tests = AgentResultJson.parse(TIMED_OUT_SUITE)
                .tests(Map.of("bordes", "tests"));

        assertThat(tests).hasSize(2);
        assertThat(tests.get(0).methodName()).isEqualTo("nullInput");
        assertThat(tests.get(0).status()).isEqualTo("FAILED");
        assertThat(tests.get(1).suite()).isEqualTo("bordes");
        assertThat(tests.get(1).className()).isEqualTo("ej4.EdgeTest");
        assertThat(tests.get(1).methodName()).isEqualTo("emptyInput");
        assertThat(tests.get(1).tags()).isEmpty();
        assertThat(tests.get(1).status()).isEqualTo("NOT_RUN");
    }

    @Test
    void anOutOfMemorySuitePublishesTheDiscoveredTestsThatNeverRanAsNotRun() {
        final String result = TIMED_OUT_SUITE.replace("\"TIMEOUT\"", "\"OOM\"");

        final List<TestResponse> tests = AgentResultJson.parse(result).tests(Map.of("bordes", "tests"));

        assertThat(tests).extracting(TestResponse::status).containsExactly("FAILED", "NOT_RUN");
    }

    @Test
    void aTestDiscoveredTwiceIsPublishedOnceAsNotRun() {
        final String result = """
                {"status":"COMPLETED","compilation":{"status":"OK"},
                 "suites":[{"id":"bordes","status":"TIMEOUT","discovered":[
                   {"class_name":"ej4.EdgeTest","method_name":"emptyInput"},
                   {"class_name":"ej4.EdgeTest","method_name":"emptyInput"}]}],
                 "tests":[]}
                """;

        final List<TestResponse> tests = AgentResultJson.parse(result).tests(Map.of("bordes", "tests"));

        assertThat(tests).hasSize(1);
        assertThat(tests.get(0).status()).isEqualTo("NOT_RUN");
    }

    @Test
    void aCompleteRunPublishesNoNotRunTest() {
        final String result = """
                {"status":"COMPLETED","compilation":{"status":"OK"},
                 "suites":[{"id":"basicos","status":"COMPLETED","discovered":[
                   {"class_name":"ej4.BasicTest","method_name":"sumaPositivos"}]}],
                 "tests":[{"suite":"basicos","class_name":"ej4.BasicTest","method_name":"sumaPositivos",
                           "tags":[],"status":"PASSED"}]}
                """;

        assertThat(AgentResultJson.parse(result).tests(Map.of("basicos", "tests")))
                .extracting(TestResponse::status)
                .containsExactly("PASSED");
    }

    @Test
    void aHiddenSuiteDoesNotNameTheTestsThatNeverRan() {
        assertThat(AgentResultJson.parse(TIMED_OUT_SUITE).tests(Map.of("bordes", "score")))
                .extracting(TestResponse::methodName)
                .containsExactly("nullInput");
    }

    @Test
    void aFailedCompilationPublishesNoNotRunTest() {
        final String result = """
                {"status":"COMPLETED","compilation":{"status":"FAILED"},
                 "suites":[{"id":"basicos","status":"ERROR","discovered":[
                   {"class_name":"ej4.BasicTest","method_name":"sumaPositivos"}]}],
                 "tests":[]}
                """;

        assertThat(AgentResultJson.parse(result).tests(Map.of("basicos", "tests"))).isEmpty();
    }

    /** Only the states a suite can end in count; anything else publishes nothing. */
    @Test
    void aSuiteWithAnUnknownStatusDoesNotPublishTheTestsThatNeverRan() {
        final String result = """
                {"status":"COMPLETED","compilation":{"status":"OK"},
                 "suites":[{"id":"pesada","status":"RUNNING","discovered":[
                   {"class_name":"ej4.HeavyTest","method_name":"heavy"}]}],
                 "tests":[]}
                """;

        assertThat(AgentResultJson.parse(result).tests(Map.of("pesada", "tests"))).isEmpty();
    }
}
