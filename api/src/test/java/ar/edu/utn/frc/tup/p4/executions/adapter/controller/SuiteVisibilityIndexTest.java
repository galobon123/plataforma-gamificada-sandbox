package ar.edu.utn.frc.tup.p4.executions.adapter.controller;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Unit tests for {@link SuiteVisibilityIndex}.
 */
class SuiteVisibilityIndexTest {

    @Test
    @DisplayName("Parses valid visibility configurations for multiple suites")
    void parsesValidVisibilities() {
        final String json = """
                {
                  "suites": [
                    { "id": "s1", "visibility": "tests" },
                    { "id": "s2", "visibility": "status" },
                    { "id": "s3", "visibility": "score" }
                  ]
                }
                """;

        final Map<String, String> index = SuiteVisibilityIndex.parse(json);

        assertThat(index).containsEntry("s1", "tests")
                .containsEntry("s2", "status")
                .containsEntry("s3", "score");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "   ", "null", "not-a-json", "{", "[]"})
    @DisplayName("Returns empty map on null, blank or malformed JSON")
    void returnsEmptyOnMalformedOrBlankInput(final String input) {
        assertThat(SuiteVisibilityIndex.parse(input)).isEmpty();
    }

    @Test
    @DisplayName("Returns empty map on null input")
    void returnsEmptyOnNullInput() {
        assertThat(SuiteVisibilityIndex.parse(null)).isEmpty();
    }

    @Test
    @DisplayName("Missing visibility key defaults to tests")
    void missingVisibilityDefaultsToTests() {
        final String json = """
                {
                  "suites": [
                    { "id": "s1", "name": "Suite 1" }
                  ]
                }
                """;

        final Map<String, String> index = SuiteVisibilityIndex.parse(json);

        assertThat(index).containsEntry("s1", "tests");
    }

    @Test
    @DisplayName("Explicit null visibility defaults to tests")
    void nullVisibilityDefaultsToTests() {
        final String json = """
                {
                  "suites": [
                    { "id": "s1", "visibility": null }
                  ]
                }
                """;

        final Map<String, String> index = SuiteVisibilityIndex.parse(json);

        assertThat(index).containsEntry("s1", "tests");
    }

    @ParameterizedTest
    @ValueSource(strings = {"Tests", "TESTS", " tests", "score ", "oculto", ""})
    @DisplayName("Unknown or non-exact string values default to tests")
    void unknownStringsDefaultToTests(final String invalid) {
        final String json = """
                {
                  "suites": [
                    { "id": "s1", "visibility": "%s" }
                  ]
                }
                """.formatted(invalid);

        final Map<String, String> index = SuiteVisibilityIndex.parse(json);

        assertThat(index).containsEntry("s1", "tests");
    }

    @Test
    @DisplayName("Non-text values (number, boolean, array, object) default to tests")
    void nonTextValuesDefaultToTests() {
        final String json = """
                {
                  "suites": [
                    { "id": "s1", "visibility": 123 },
                    { "id": "s2", "visibility": true },
                    { "id": "s3", "visibility": ["score"] },
                    { "id": "s4", "visibility": { "nested": "val" } }
                  ]
                }
                """;

        final Map<String, String> index = SuiteVisibilityIndex.parse(json);

        assertThat(index).containsEntry("s1", "tests")
                .containsEntry("s2", "tests")
                .containsEntry("s3", "tests")
                .containsEntry("s4", "tests");
    }

    @Test
    @DisplayName("Suites without id are ignored without throwing")
    void suitesWithoutIdAreIgnored() {
        final String json = """
                {
                  "suites": [
                    { "visibility": "score" },
                    { "id": "valid", "visibility": "status" }
                  ]
                }
                """;

        final Map<String, String> index = SuiteVisibilityIndex.parse(json);

        assertThat(index).containsOnlyKeys("valid")
                .containsEntry("valid", "status");
    }
}
