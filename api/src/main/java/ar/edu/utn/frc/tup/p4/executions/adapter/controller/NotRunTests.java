package ar.edu.utn.frc.tup.p4.executions.adapter.controller;

import com.fasterxml.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The tests a suite discovered and never ran, published as {@code NOT_RUN} (issue 385).
 *
 * <p>The runner only reports the methods it managed to invoke, so a suite that timed out or died
 * leaves its pending methods out of the result. The score already counts them as not run; this
 * class says so in the response, so the student can tell "this test does not exist" from "this
 * test never ran". A suite that does not name its tests never publishes them.</p>
 */
final class NotRunTests {

    /** Status of a test the runner never got to execute. */
    private static final String NOT_RUN_STATUS = "NOT_RUN";

    /** Suite states whose discovered tests can lack a result (issue 385). */
    private static final Set<String> SUITE_STATUSES_WITH_MISSING_TESTS = Set.of("COMPLETED", "ERROR", "TIMEOUT", "OOM");

    /** Separator between the parts of a test key; it never appears in a class or a method name. */
    private static final String KEY_SEPARATOR = "\u0000";

    private NotRunTests() {
        // Utility class
    }

    /**
     * @param root the result of the agent, already parsed
     * @param reportedTests the tests the agent reported with a result
     * @param visibilityById map of suite id to visibility
     * @param compilation the compilation the agent reported, null when it did not report one
     * @return one entry per discovered test without a result, empty when there is none
     */
    static List<TestResponse> of(final JsonNode root, final List<TestResponse> reportedTests,
                                 final Map<String, String> visibilityById, final CompilationResponse compilation) {
        if (compilation != null && "FAILED".equals(compilation.status())) {
            return List.of();
        }
        final Set<String> reported = reportedKeys(reportedTests);
        final List<TestResponse> notRun = new ArrayList<>();
        for (final JsonNode suite : root.path("suites")) {
            notRun.addAll(notRunOf(suite, reported, visibilityById));
        }
        return notRun;
    }

    private static List<TestResponse> notRunOf(final JsonNode suite, final Set<String> reported,
                                                final Map<String, String> visibilityById) {
        final String suiteId = AgentResultJson.text(suite, "id");
        if (suiteId == null || !SUITE_STATUSES_WITH_MISSING_TESTS.contains(AgentResultJson.text(suite, "status"))) {
            return List.of();
        }
        if (!SuiteVisibilityIndex.DEFAULT_VISIBILITY
                .equals(SuiteVisibilityIndex.visibilityOf(visibilityById, suiteId))) {
            return List.of();
        }
        final List<TestResponse> notRun = new ArrayList<>();
        for (final JsonNode ref : suite.path("discovered")) {
            final TestResponse entry = notRunEntry(suiteId, ref, reported);
            if (entry != null) {
                notRun.add(entry);
            }
        }
        return notRun;
    }

    /**
     * @param suiteId id of the suite that discovered the test
     * @param ref the discovered test of the agent result
     * @param reported the keys of the tests that already have a result; the key of every entry
     *                 returned is added, so a test discovered twice is published once
     * @return the NOT_RUN entry of the discovered test, null when it has a result or is malformed
     */
    private static TestResponse notRunEntry(final String suiteId, final JsonNode ref, final Set<String> reported) {
        final String className = AgentResultJson.text(ref, "class_name");
        final String methodName = AgentResultJson.text(ref, "method_name");
        if (className == null || methodName == null || !reported.add(key(suiteId, className, methodName))) {
            return null;
        }
        return new TestResponse(suiteId, className, methodName, List.of(), NOT_RUN_STATUS);
    }

    private static Set<String> reportedKeys(final List<TestResponse> reportedTests) {
        final Set<String> keys = new HashSet<>();
        for (final TestResponse test : reportedTests) {
            keys.add(key(test.suite(), test.className(), test.methodName()));
        }
        return keys;
    }

    private static String key(final String suite, final String className, final String methodName) {
        return String.join(KEY_SEPARATOR, trimmed(suite), trimmed(className), trimmed(methodName));
    }

    private static String trimmed(final String value) {
        return value == null ? "" : value.trim();
    }
}
