package ar.edu.utn.frc.tup.p4.grading.adapter;

import ar.edu.utn.frc.tup.p4.grading.domain.composition.CompositionPlan;
import ar.edu.utn.frc.tup.p4.grading.domain.composition.ResultCheck;
import ar.edu.utn.frc.tup.p4.grading.domain.composition.ResultRejection;
import ar.edu.utn.frc.tup.p4.grading.domain.scoring.NormalizedResult;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class AgentResultReaderV2Test {

    private static final CompositionPlan PLAN = CompositionPlan.of(
            List.of("api-a", "api-b", "web-ui"), List.of("api-a", "web-ui"),
            new LinkedHashMap<>(Map.of("a-basic", "api-a", "ui-smoke", "web-ui")));

    private static final String V1_RESULT = """
            {"status":"COMPLETED","compilation":{"status":"OK"},
             "suites":[{"id":"a-basic","status":"COMPLETED","discovered":[]}],
             "tests":[]}
            """;

    private static String v2(final String version, final String suites) {
        return "{\"schema_version\":" + version + ",\"status\":\"COMPLETED\",\"compilation\":{\"status\":\"OK\"},"
                + "\"suites\":" + suites + ",\"tests\":[]}";
    }

    private static String suite(final String id, final String component) {
        final String comp = component == null ? "" : ",\"component_id\":\"" + component + "\"";
        return "{\"id\":\"" + id + "\",\"status\":\"COMPLETED\",\"discovered\":[]" + comp + "}";
    }

    private static ResultRejection reject(final String json) {
        return AgentResultReader.checkAgainstPlan(PLAN, json).rejection();
    }

    @Test
    @DisplayName("A v2 result that reports exactly the plan suites under their components is accepted")
    void matchingV2IsAccepted() {
        final ResultCheck check = AgentResultReader.checkAgainstPlan(PLAN,
                v2("2", "[" + suite("ui-smoke", "web-ui") + "," + suite("a-basic", "api-a") + "]"));

        assertThat(check.accepted()).isTrue();
    }

    @Test
    @DisplayName("Missing, blank, unreadable or non-object payloads fail closed as unsupported version")
    void unreadablePayloadsFailClosed() {
        assertThat(reject(null)).isEqualTo(ResultRejection.UNSUPPORTED_RESULT_VERSION);
        assertThat(reject("  ")).isEqualTo(ResultRejection.UNSUPPORTED_RESULT_VERSION);
        assertThat(reject("{not json")).isEqualTo(ResultRejection.UNSUPPORTED_RESULT_VERSION);
        assertThat(reject("null")).isEqualTo(ResultRejection.UNSUPPORTED_RESULT_VERSION);
        assertThat(reject("[2]")).isEqualTo(ResultRejection.UNSUPPORTED_RESULT_VERSION);
    }

    @Test
    @DisplayName("A v1 result (no marker) or any version other than 2 or 3 is never accepted")
    void onlySupportedVersionsAccepted() {
        assertThat(reject(V1_RESULT)).isEqualTo(ResultRejection.UNSUPPORTED_RESULT_VERSION);
        final String suites = "[" + suite("a-basic", "api-a") + "," + suite("ui-smoke", "web-ui") + "]";
        assertThat(reject(v2("1", suites))).isEqualTo(ResultRejection.UNSUPPORTED_RESULT_VERSION);
        assertThat(reject(v2("4", suites))).isEqualTo(ResultRejection.UNSUPPORTED_RESULT_VERSION);
        assertThat(reject(v2("\"2\"", suites))).isEqualTo(ResultRejection.UNSUPPORTED_RESULT_VERSION);
        assertThat(reject(v2("2.0", suites))).isEqualTo(ResultRejection.UNSUPPORTED_RESULT_VERSION);
        assertThat(reject(v2("null", suites))).isEqualTo(ResultRejection.UNSUPPORTED_RESULT_VERSION);
    }

    @Test
    @DisplayName("Missing, extra, duplicated or mis-correlated suites reject the whole result")
    void suiteMismatchesAreRejected() {
        assertThat(reject(v2("2", "[" + suite("a-basic", "api-a") + "]")))
                .isEqualTo(ResultRejection.SUITE_MISSING);
        assertThat(reject(v2("2", "{}"))).isEqualTo(ResultRejection.SUITE_MISSING);
        assertThat(reject(v2("2", "[" + suite("a-basic", "api-a") + "," + suite("ui-smoke", "web-ui") + ","
                + suite("extra", "api-a") + "]"))).isEqualTo(ResultRejection.SUITE_UNEXPECTED);
        assertThat(reject(v2("2", "[" + suite("a-basic", "api-a") + "," + suite("a-basic", "api-a") + "]")))
                .isEqualTo(ResultRejection.SUITE_DUPLICATED);
        assertThat(reject(v2("2", "[" + suite("a-basic", "web-ui") + "," + suite("ui-smoke", "web-ui") + "]")))
                .isEqualTo(ResultRejection.COMPONENT_MISMATCH);
    }

    @Test
    @DisplayName("A suite without a usable id or component_id is rejected instead of skipped")
    void malformedSuiteEntriesAreNotSkipped() {
        final String good = suite("ui-smoke", "web-ui");
        assertThat(reject(v2("2", "[" + suite("a-basic", null) + "," + good + "]")))
                .isEqualTo(ResultRejection.COMPONENT_MISMATCH);
        assertThat(reject(v2("2", "[{\"id\":\"a-basic\",\"component_id\":7}," + good + "]")))
                .isEqualTo(ResultRejection.COMPONENT_MISMATCH);
        assertThat(reject(v2("2", "[{\"component_id\":\"api-a\"}," + good + "]")))
                .isEqualTo(ResultRejection.SUITE_UNEXPECTED);
        assertThat(reject(v2("2", "[\"a-basic\"," + good + "]")))
                .isEqualTo(ResultRejection.SUITE_UNEXPECTED);
    }

    @Test
    @DisplayName("No v2 rejection is the student's fault")
    void rejectionsAreNeverStudentFault() {
        assertThat(AgentResultReader.checkAgainstPlan(PLAN, V1_RESULT).rejection().studentFault()).isFalse();
    }

    @Test
    @DisplayName("declaresSchemaVersion is true for any root schema_version and false for v1, blank or non-object")
    void declaresSchemaVersionDetectsAnyVersionedObject() {
        assertThat(AgentResultReader.declaresSchemaVersion(v2("2", "[]"))).isTrue();
        assertThat(AgentResultReader.declaresSchemaVersion(v2("\"2\"", "[]"))).isTrue();
        assertThat(AgentResultReader.declaresSchemaVersion(v2("null", "[]"))).isTrue();
        assertThat(AgentResultReader.declaresSchemaVersion(V1_RESULT)).isFalse();
        assertThat(AgentResultReader.declaresSchemaVersion(null)).isFalse();
        assertThat(AgentResultReader.declaresSchemaVersion("{not json")).isFalse();
        assertThat(AgentResultReader.declaresSchemaVersion("[{\"schema_version\":2}]")).isFalse();
    }

    @Test
    @DisplayName("componentsWithoutSuites extracts failed components for v3, empty for all OK or non-v3")
    void componentsWithoutSuitesExtraction() {
        final String v3WithFailedComponent = """
                {
                  "schema_version": 3,
                  "status": "COMPLETED",
                  "compilation": {"status": "OK"},
                  "components": [
                    {"component_id": "api-a", "status": "COMPLETED", "compilation": {"status": "FAILED", "reason": "syntax error"}},
                    {"component_id": "web-ui", "status": "COMPLETED", "compilation": {"status": "OK"}}
                  ],
                  "suites": [],
                  "tests": []
                }
                """;

        assertThat(AgentResultReader.componentsWithoutSuites(v3WithFailedComponent))
                .containsExactly("api-a");

        final String v3AllOk = """
                {
                  "schema_version": 3,
                  "status": "COMPLETED",
                  "compilation": {"status": "OK"},
                  "components": [
                    {"component_id": "api-a", "status": "COMPLETED", "compilation": {"status": "OK"}},
                    {"component_id": "web-ui", "status": "COMPLETED", "compilation": {"status": "OK"}}
                  ],
                  "suites": [],
                  "tests": []
                }
                """;

        assertThat(AgentResultReader.componentsWithoutSuites(v3AllOk)).isEmpty();

        final String v2WithFailedCompilation = """
                {
                  "schema_version": 2,
                  "status": "COMPLETED",
                  "compilation": {"status": "FAILED"},
                  "suites": [],
                  "tests": []
                }
                """;

        // For v2, componentsWithoutSuites must return empty set
        assertThat(AgentResultReader.componentsWithoutSuites(v2WithFailedCompilation)).isEmpty();
    }

    @Test
    @DisplayName("v1 reading is unchanged: normalized() still ignores schema_version and component_id")
    void v1ReadingIsUnchangedByV2Keys() {
        final String withV2Keys = v2("2", "[" + suite("a-basic", "api-a") + "]");
        final String plain = "{\"status\":\"COMPLETED\",\"compilation\":{\"status\":\"OK\"},"
                + "\"suites\":[{\"id\":\"a-basic\",\"status\":\"COMPLETED\",\"discovered\":[]}],\"tests\":[]}";

        final NormalizedResult v2Keys = AgentResultReader.normalized(withV2Keys);
        final NormalizedResult v1 = AgentResultReader.normalized(plain);

        assertThat(v2Keys).isEqualTo(v1);
    }
}
