package ar.edu.utn.frc.tup.p4.grading.adapter;

import ar.edu.utn.frc.tup.p4.grading.domain.scoring.Compilation;
import ar.edu.utn.frc.tup.p4.grading.domain.scoring.NormalizedResult;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;


import static org.assertj.core.api.Assertions.assertThat;

/**
 * Shapes of the agent result that {@code AgentResultReaderTest} does not cover: non-array suites and tests,
 * blank suite ids and non-text tags.
 */
class AgentResultReaderBoundaryTest {

    @Nested
    @DisplayName("Suites parsing resilience and filtering")
    class SuitesBoundaries {

        @Test
        @DisplayName("Non-array suites section is gracefully ignored as empty list")
        void nonArraySuitesIgnored() {
            String json = "{\"suites\":\"not an array\"}";
            NormalizedResult result = AgentResultReader.normalized(json);

            assertThat(result.suites()).isEmpty();
        }

        @Test
        @DisplayName("Suite entries without id or with blank id are dropped")
        void blankSuiteIdsDropped() {
            String json = """
                    {"suites":[
                        {"id":"", "status":"COMPLETED"},
                        {"id":"   ", "status":"COMPLETED"},
                        {"status":"COMPLETED"},
                        {"id":"valid-suite", "status":"COMPLETED"}
                    ]}""";
            NormalizedResult result = AgentResultReader.normalized(json);

            assertThat(result.suites()).hasSize(1);
            assertThat(result.suites().get(0).id()).isEqualTo("valid-suite");
        }

    }

    @Nested
    @DisplayName("Tests parsing resilience and filtering")
    class TestsBoundaries {

        @Test
        @DisplayName("Non-array tests section is gracefully ignored as empty list")
        void nonArrayTestsIgnored() {
            String json = "{\"tests\":{\"suite\":\"s1\"}}";
            NormalizedResult result = AgentResultReader.normalized(json);

            assertThat(result.tests()).isEmpty();
        }

        @Test
        @DisplayName("Non-textual tags (numbers, booleans, objects) in tag array are filtered out")
        void nonTextualTagsFiltered() {
            String json = """
                    {"tests":[{
                        "suite":"s", "class_name":"p.A", "method_name":"m",
                        "status":"PASSED", "tags":["valid", 123, true, null, "another"]
                    }]}""";
            NormalizedResult result = AgentResultReader.normalized(json);

            assertThat(result.tests()).hasSize(1);
            assertThat(result.tests().get(0).tags()).containsExactly("valid", "another");
        }
    }

}
