package ar.edu.utn.frc.tup.p4.grading.adapter;

import ar.edu.utn.frc.tup.p4.grading.domain.config.GradingConfig;
import ar.edu.utn.frc.tup.p4.grading.domain.config.GradingSelect;
import ar.edu.utn.frc.tup.p4.grading.domain.config.GradingSuite;
import ar.edu.utn.frc.tup.p4.grading.domain.config.ScoringMode;
import ar.edu.utn.frc.tup.p4.grading.domain.scoring.Compilation;
import ar.edu.utn.frc.tup.p4.grading.domain.scoring.NormalizedResult;
import ar.edu.utn.frc.tup.p4.grading.domain.scoring.NormalizedSuite;
import ar.edu.utn.frc.tup.p4.grading.domain.scoring.NormalizedTest;
import ar.edu.utn.frc.tup.p4.grading.domain.scoring.ScoreResult;
import ar.edu.utn.frc.tup.p4.grading.domain.scoring.SuiteState;
import ar.edu.utn.frc.tup.p4.grading.domain.scoring.TestRef;
import ar.edu.utn.frc.tup.p4.grading.domain.scoring.TestStatus;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AgentResultReaderTest {

    private static final String BASIC_TEST_CLASS = "ej4.BasicTest";

    /**
     * Resultado del agente en el formato real de HU-4.4: snake_case, un campo extra {@code message}
     * dentro de un test y la {@code evidence} al final, todo lo que el lector debe ignorar.
     */
    private static final String FULL_RESULT = """
            {"status":"COMPLETED","compilation":{"status":"OK"},
             "suites":[{"id":"basicos","status":"COMPLETED",
                        "discovered":[{"class_name":"ej4.BasicTest","method_name":"sumaPositivos"},
                                      {"class_name":"ej4.BasicTest","method_name":"restaPositivos"}]}],
             "tests":[{"suite":"basicos","class_name":"ej4.BasicTest","method_name":"sumaPositivos",
                       "tags":["smoke"],"status":"PASSED","message":"ok"},
                      {"suite":"basicos","class_name":"ej4.BasicTest","method_name":"restaPositivos",
                       "tags":[],"status":"FAILED"}],
             "evidence":{"stdout":"secreto","stderr":"","truncated":false}}
            """;

    @Test
    @DisplayName("normalized() reads compilation, suites and tests from the result JSON")
    void readsCompilationSuitesAndTests() {
        final NormalizedResult result = AgentResultReader.normalized(FULL_RESULT);

        assertThat(result.compilation()).isEqualTo(Compilation.ok());
        assertThat(result.isCompiled()).isTrue();
        assertThat(result.suites()).containsExactly(
                new NormalizedSuite("basicos", SuiteState.COMPLETED, List.of(
                        new TestRef(BASIC_TEST_CLASS, "sumaPositivos"),
                        new TestRef(BASIC_TEST_CLASS, "restaPositivos"))));
        assertThat(result.tests()).containsExactly(
                new NormalizedTest("basicos", BASIC_TEST_CLASS, "sumaPositivos",
                        List.of("smoke"), TestStatus.PASSED),
                new NormalizedTest("basicos", BASIC_TEST_CLASS, "restaPositivos",
                        List.of(), TestStatus.FAILED));
    }

    @Test
    @DisplayName("a compilation status other than OK reads as FAILED")
    void nonOkCompilationReadsAsFailed() {
        final NormalizedResult result = AgentResultReader.normalized(
                "{\"status\":\"COMPLETED\",\"compilation\":{\"status\":\"FAILED\"}}");

        assertThat(result.compilation()).isEqualTo(Compilation.failed());
        assertThat(result.isCompiled()).isFalse();
    }

    @Test
    @DisplayName("an absent compilation section reads as null (timeout / OOM payload)")
    void absentCompilationReadsAsNull() {
        final NormalizedResult result = AgentResultReader.normalized("{\"status\":\"TIMEOUT\"}");

        assertThat(result.compilation()).isNull();
        assertThat(result.isCompiled()).isFalse();
        assertThat(result.suites()).isEmpty();
        assertThat(result.tests()).isEmpty();
    }

    @Test
    @DisplayName("missing, blank or unreadable payloads read as an empty result")
    void missingOrUnreadablePayloadsReadAsEmpty() {
        for (final String payload : List.of("", "   ", "not json", "{", "null")) {
            final NormalizedResult result = AgentResultReader.normalized(payload);
            assertThat(result.compilation()).as("payload <%s>", payload).isNull();
            assertThat(result.suites()).as("payload <%s>", payload).isEmpty();
            assertThat(result.tests()).as("payload <%s>", payload).isEmpty();
        }

        assertThat(AgentResultReader.normalized(null).compilation()).isNull();
        assertThat(AgentResultReader.normalized(null).suites()).isEmpty();
    }

    @Test
    @DisplayName("an unknown suite state defaults to ERROR and keeps its discovered tests")
    void unknownSuiteStateDefaultsToError() {
        final NormalizedResult result = AgentResultReader.normalized("""
                {"suites":[{"id":"s1","status":"BOGUS",
                            "discovered":[{"class_name":"ej4.BasicTest","method_name":"m"}]}]}
                """);

        assertThat(result.suites()).containsExactly(
                new NormalizedSuite("s1", SuiteState.ERROR, List.of(new TestRef(BASIC_TEST_CLASS, "m"))));
    }

    @Test
    @DisplayName("an unknown suite state does not award points even if tests are reported as PASSED")
    void unknownSuiteStateDoesNotAwardPoints() {
        final GradingConfig config = config(List.of(suite("s1", 100, ScoringMode.ALL_OR_NOTHING, List.of(BASIC_TEST_CLASS))));
        final String payload = """
                {"compilation":{"status":"OK"},
                 "suites":[{"id":"s1","status":"INVALID_STATE",
                            "discovered":[{"class_name":"ej4.BasicTest","method_name":"m"}]}],
                 "tests":[{"suite":"s1","class_name":"ej4.BasicTest","method_name":"m","status":"PASSED"}]}
                """;

        final ScoreResult score = AgentResultReader.score(config, payload);
        assertThat(score.earned()).isEqualByComparingTo(java.math.BigDecimal.ZERO);
        assertThat(score.suites().get(0).earned()).isEqualByComparingTo(java.math.BigDecimal.ZERO);
        assertThat(score.suites().get(0).passedTests()).isEqualTo(0);
    }

    @Test
    @DisplayName("a suite without id is skipped")
    void suiteWithoutIdIsSkipped() {
        final NormalizedResult result = AgentResultReader.normalized("""
                {"suites":[{"status":"COMPLETED"},{"id":"s1","status":"COMPLETED","discovered":[]}]}
                """);

        assertThat(result.suites()).extracting(NormalizedSuite::id).containsExactly("s1");
    }

    @Test
    @DisplayName("test entries with an unknown or missing status are skipped")
    void testEntriesWithUnknownStatusAreSkipped() {
        final NormalizedResult result = AgentResultReader.normalized("""
                {"tests":[{"suite":"s1","class_name":"ej4.BasicTest","method_name":"ok","status":"PASSED"},
                          {"suite":"s1","class_name":"ej4.BasicTest","method_name":"weird","status":"BOGUS"},
                          {"suite":"s1","class_name":"ej4.BasicTest","method_name":"nostatus"}]}
                """);

        assertThat(result.tests()).containsExactly(
                new NormalizedTest("s1", BASIC_TEST_CLASS, "ok", TestStatus.PASSED));
    }

    @Test
    @DisplayName("test entries missing suite, class or method are skipped")
    void malformedTestEntriesAreSkipped() {
        final NormalizedResult result = AgentResultReader.normalized("""
                {"tests":[{"class_name":"ej4.BasicTest","method_name":"m","status":"PASSED"},
                          {"suite":"s1","method_name":"m","status":"PASSED"},
                          {"suite":"s1","class_name":"ej4.BasicTest","status":"PASSED"}]}
                """);

        assertThat(result.tests()).isEmpty();
    }

    @Test
    @DisplayName("absent or non-array tags read as an empty list")
    void absentOrNonArrayTagsReadAsEmpty() {
        final NormalizedResult result = AgentResultReader.normalized("""
                {"tests":[{"suite":"s1","class_name":"ej4.BasicTest","method_name":"a","status":"PASSED"},
                          {"suite":"s1","class_name":"ej4.BasicTest","method_name":"b",
                           "tags":"smoke","status":"PASSED"}]}
                """);

        assertThat(result.tests()).extracting(NormalizedTest::tags).containsExactly(List.of(), List.of());
    }

    @Test
    @DisplayName("score() parses the JSON and applies the grading configuration (HU-4.2)")
    void scoreParsesJsonAndAppliesConfiguration() {
        final GradingConfig config = config(List.of(
                suite("basicos", 40, ScoringMode.PROPORTIONAL, List.of(BASIC_TEST_CLASS))));

        final ScoreResult score = AgentResultReader.score(config, FULL_RESULT);

        assertThat(score.earned()).isEqualByComparingTo(new BigDecimal("50.00"));
        assertThat(score.max()).isEqualByComparingTo(new BigDecimal("100.00"));
        assertThat(score.suites()).hasSize(1);
    }

    @Test
    @DisplayName("an unreadable payload scores zero earned against the configured maximum")
    void unreadablePayloadScoresZeroEarned() {
        final GradingConfig config = config(List.of(
                suite("basicos", 40, ScoringMode.PROPORTIONAL, List.of(BASIC_TEST_CLASS))));

        final ScoreResult score = AgentResultReader.score(config, "not json");

        assertThat(score.earned()).isEqualByComparingTo(new BigDecimal("0.00"));
        assertThat(score.max()).isEqualByComparingTo(new BigDecimal("100.00"));
    }

    @Test
    @DisplayName("score() rejects a null configuration")
    void scoreRejectsNullConfiguration() {
        assertThatThrownBy(() -> AgentResultReader.score(null, FULL_RESULT))
                .isInstanceOf(NullPointerException.class)
                .hasMessageContaining("config must not be null");
    }

    private static GradingSuite suite(final String id, final int points,
                                      final ScoringMode mode, final List<String> classes) {
        return new GradingSuite(id, id, points, new GradingSelect(classes), mode);
    }

    private static GradingConfig config(final List<GradingSuite> suites) {
        return new GradingConfig(1, "java21-junit", "runner-image@sha256:abc", null, suites);
    }
}
