package ar.edu.utn.frc.tup.p4.grading.adapter.controller;

import ar.edu.utn.frc.tup.p4.grading.domain.InvalidAgentResultException;
import ar.edu.utn.frc.tup.p4.grading.domain.ResultEnvelope;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Cases of {@link ResultEnvelopeReader} that {@code ResultEnvelopeReaderTest} does not cover: valid multi-byte
 * characters and duplicate keys other than {@code job_id}.
 */
class ResultEnvelopeReaderBoundaryTest {

    private static final long JOB_ID = 42L;

    private static byte[] utf8(final String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    @Nested
    @DisplayName("UTF-8 strict decoding and byte corruptions")
    class Utf8DecodingBoundaries {

        @Test
        @DisplayName("Valid multi-byte UTF-8 sequences (accents, emojis) parse smoothly")
        void validMultiByteCharactersParse() {
            String json = "{\"job_id\":\"42\",\"message\":\"Éxito total 🚀 y más\"}";
            ResultEnvelope envelope = ResultEnvelopeReader.parse(JOB_ID, utf8(json));

            assertThat(envelope.json()).isEqualTo(json);
        }
    }

    @Nested
    @DisplayName("Root structure and duplicate key checks")
    class StructureAndDuplicates {

        @ParameterizedTest(name = "duplicate root key: {0}")
        @ValueSource(strings = {
                "{\"job_id\":\"42\",\"status\":\"OK\",\"status\":\"FAILED\"}",
                "{\"job_id\":\"42\",\"dup\":1,\"dup\":2}"
        })
        @DisplayName("Strict duplicate detection rejects duplicate keys in JSON objects")
        void duplicateKeysRejected(final String json) {
            assertThatThrownBy(() -> ResultEnvelopeReader.parse(JOB_ID, utf8(json)))
                    .isInstanceOf(InvalidAgentResultException.class)
                    .hasMessage("The result is not valid JSON");
        }

    }

}
