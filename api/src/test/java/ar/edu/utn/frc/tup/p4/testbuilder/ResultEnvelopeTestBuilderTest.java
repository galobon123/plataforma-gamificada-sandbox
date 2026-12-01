package ar.edu.utn.frc.tup.p4.testbuilder;

import ar.edu.utn.frc.tup.p4.grading.domain.ResultEnvelope;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class ResultEnvelopeTestBuilderTest {

    @Test
    @DisplayName("aResultEnvelope builds and parses a valid JSON result envelope")
    void buildsValidResultEnvelope() {
        final ResultEnvelope envelope = ResultEnvelopeTestBuilder.aResultEnvelope()
                .withJobId(77L)
                .withStatus("PASSED")
                .withScores(10.0, 10.0)
                .build();

        assertThat(envelope.json()).contains("\"job_id\":\"77\"");
        assertThat(envelope.json()).contains("\"status\":\"PASSED\"");
        assertThat(envelope.json()).contains("\"score\":10.0");
    }

    @Test
    @DisplayName("toJson produces valid payload string with custom suites")
    void producesJsonString() {
        final String json = ResultEnvelopeTestBuilder.aResultEnvelope()
                .withJobId(99L)
                .withSuitesJson("[{\"id\":\"custom-suite\",\"status\":\"ERROR\"}]")
                .toJson();

        assertThat(json).contains("\"job_id\":\"99\"");
        assertThat(json).contains("custom-suite");
    }
}
