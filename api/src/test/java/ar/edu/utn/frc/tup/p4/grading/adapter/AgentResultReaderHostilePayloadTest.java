package ar.edu.utn.frc.tup.p4.grading.adapter;

import ar.edu.utn.frc.tup.p4.grading.domain.scoring.Compilation;
import ar.edu.utn.frc.tup.p4.grading.domain.scoring.NormalizedResult;
import ar.edu.utn.frc.tup.p4.grading.domain.scoring.SuiteState;
import ar.edu.utn.frc.tup.p4.grading.domain.scoring.TestStatus;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;


import static org.assertj.core.api.Assertions.assertThat;

/**
 * Foreign fields, duplicate suites and tests, and unicode or escaped identifiers read by {@link AgentResultReader}.
 */
class AgentResultReaderHostilePayloadTest {

    private static final String BASIC_CLASS = "com.example.CalculatorTest";

    @Nested
    @DisplayName("Hostile field injection and extra metadata")
    class FieldInjection {

        @Test
        @DisplayName("Payload with injected prototype properties and foreign fields parses safely")
        void foreignFieldsAndPrototypeIgnored() {
            String json = """
                    {
                        "__proto__": {"polluted": true},
                        "constructor": {"prototype": {"isAdmin": true}},
                        "injected_admin_flag": true,
                        "compilation": {"status": "OK", "extra_notes": "fake note"},
                        "suites": [
                            {"id": "suite1", "status": "COMPLETED", "foreign": "drop table students;"}
                        ],
                        "tests": [
                            {"suite": "suite1", "class_name": "p.A", "method_name": "m1", "status": "PASSED", "extra": 42}
                        ]
                    }""";

            NormalizedResult result = AgentResultReader.normalized(json);

            assertThat(result.compilation()).isEqualTo(Compilation.ok());
            assertThat(result.suites()).hasSize(1);
            assertThat(result.suites().get(0).id()).isEqualTo("suite1");
            assertThat(result.tests()).hasSize(1);
            assertThat(result.tests().get(0).status()).isEqualTo(TestStatus.PASSED);
        }
    }

    @Nested
    @DisplayName("Duplicate items in suites and tests arrays")
    class DuplicateArrayEntries {

        @Test
        @DisplayName("Duplicate suite IDs in JSON array are preserved as discrete normalized suites without error")
        void duplicateSuitesPreserved() {
            String json = """
                    {
                        "compilation": {"status": "OK"},
                        "suites": [
                            {"id": "duplicate-suite", "status": "COMPLETED"},
                            {"id": "duplicate-suite", "status": "TIMEOUT"}
                        ]
                    }""";

            NormalizedResult result = AgentResultReader.normalized(json);

            assertThat(result.suites()).hasSize(2);
            assertThat(result.suites().get(0).status()).isEqualTo(SuiteState.COMPLETED);
            assertThat(result.suites().get(1).status()).isEqualTo(SuiteState.TIMEOUT);
        }

        @Test
        @DisplayName("Duplicate test records in JSON array are preserved for score calculator resolution")
        void duplicateTestsPreserved() {
            String json = """
                    {
                        "compilation": {"status": "OK"},
                        "suites": [{"id": "s1", "status": "COMPLETED"}],
                        "tests": [
                            {"suite": "s1", "class_name": "p.A", "method_name": "m1", "status": "PASSED"},
                            {"suite": "s1", "class_name": "p.A", "method_name": "m1", "status": "FAILED"}
                        ]
                    }""";

            NormalizedResult result = AgentResultReader.normalized(json);

            assertThat(result.tests()).hasSize(2);
            assertThat(result.tests().get(0).status()).isEqualTo(TestStatus.PASSED);
            assertThat(result.tests().get(1).status()).isEqualTo(TestStatus.FAILED);
        }
    }

    @Nested
    @DisplayName("Special characters and Unicode resilience")
    class SpecialCharactersAndUnicode {

        @Test
        @DisplayName("Test and suite identifiers with UTF-8 accented characters and emojis parse correctly")
        void unicodeIdentifiersSupported() {
            String json = """
                    {
                        "compilation": {"status": "OK"},
                        "suites": [{"id": "matemáticas_🚀", "status": "COMPLETED"}],
                        "tests": [
                            {"suite": "matemáticas_🚀", "class_name": "p.DiseñoTest", "method_name": "cálculoRápido", "status": "PASSED"}
                        ]
                    }""";

            NormalizedResult result = AgentResultReader.normalized(json);

            assertThat(result.suites().get(0).id()).isEqualTo("matemáticas_🚀");
            assertThat(result.tests().get(0).suite()).isEqualTo("matemáticas_🚀");
            assertThat(result.tests().get(0).className()).isEqualTo("p.DiseñoTest");
            assertThat(result.tests().get(0).methodName()).isEqualTo("cálculoRápido");
        }

        @ParameterizedTest(name = "test name with special chars: {0}")
        @CsvSource(delimiter = '|', value = {
                "testWith\\\"EscapedQuotes\\\"|testWith\"EscapedQuotes\"",
                "testWith/ForwardSlashes|testWith/ForwardSlashes",
                "testWith\\\\DoubleBackslashes|testWith\\DoubleBackslashes",
                "testWith<HTML><Tags>Inside|testWith<HTML><Tags>Inside"
        })
        @DisplayName("Method names containing escaped quotes or path characters are extracted verbatim")
        void trickyMethodNamesExtracted(final String methodName, final String unescaped) {
            String json = """
                    {
                        "compilation": {"status": "OK"},
                        "suites": [{"id": "s1", "status": "COMPLETED"}],
                        "tests": [
                            {"suite": "s1", "class_name": "p.A", "method_name": "%s", "status": "PASSED"}
                        ]
                    }""".formatted(methodName);

            NormalizedResult result = AgentResultReader.normalized(json);

            assertThat(result.tests()).hasSize(1);
            assertThat(result.tests().get(0).methodName()).isEqualTo(unescaped);
        }
    }
}
