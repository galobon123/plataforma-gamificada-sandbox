package ar.edu.utn.frc.tup.p4.grading.adapter.controller;

import ar.edu.utn.frc.tup.p4.grading.domain.InvalidAgentResultException;
import ar.edu.utn.frc.tup.p4.grading.domain.ResultJobMismatchException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * HU-3.1-T5: the content rules of the delivered result (UTF-8, one JSON
 * object, root {@code job_id} equal to the path id).
 */
class ResultEnvelopeReaderTest {

    private static final long JOB = 7L;

    private static byte[] utf8(final String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    @Test
    @DisplayName("invalid UTF-8 is SANDBOX_RESULT_INVALID")
    void badUtf8Invalid() {
        final byte[] body = {'{', '"', 'a', '"', ':', '"', (byte) 0xC3, (byte) 0x28, '"', '}'};

        assertThatThrownBy(() -> ResultEnvelopeReader.parse(JOB, body))
                .isInstanceOf(InvalidAgentResultException.class);
    }

    @Test
    @DisplayName("text that is not JSON is SANDBOX_RESULT_INVALID")
    void notJsonInvalid() {
        assertThatThrownBy(() -> ResultEnvelopeReader.parse(JOB, utf8("not json")))
                .isInstanceOf(InvalidAgentResultException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"[]", "\"text\"", "7", "null", "", "   "})
    @DisplayName("a JSON root that is not an object is SANDBOX_RESULT_INVALID")
    void nonObjectRootInvalid(final String body) {
        assertThatThrownBy(() -> ResultEnvelopeReader.parse(JOB, utf8(body)))
                .isInstanceOf(InvalidAgentResultException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"{\"job_id\":\"7\"}x", "{\"job_id\":\"7\"}{\"job_id\":\"7\"}"})
    @DisplayName("tokens after the object are SANDBOX_RESULT_INVALID")
    void trailingTokensInvalid(final String body) {
        assertThatThrownBy(() -> ResultEnvelopeReader.parse(JOB, utf8(body)))
                .isInstanceOf(InvalidAgentResultException.class);
    }

    @Test
    @DisplayName("a duplicate key is SANDBOX_RESULT_INVALID")
    void duplicateJobIdInvalid() {
        assertThatThrownBy(() -> ResultEnvelopeReader.parse(JOB, utf8("{\"job_id\":\"7\",\"job_id\":\"8\"}")))
                .isInstanceOf(InvalidAgentResultException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "{\"job_id\":\"7\",\"evidence\":{\"stdout\":[\"a\\u0000b\"]}}",
        "{\"job_id\":\"7\",\"k\\u0000\":1}"
    })
    @DisplayName("an escaped NUL, which PostgreSQL jsonb rejects, is SANDBOX_RESULT_INVALID")
    void escapedNulInvalid(final String body) {
        assertThatThrownBy(() -> ResultEnvelopeReader.parse(JOB, utf8(body)))
                .isInstanceOf(InvalidAgentResultException.class);
    }

    @Test
    @DisplayName("an escaped backslash followed by u0000 is plain text, not a NUL")
    void escapedBackslashIsNotNul() {
        final String json = "{\"job_id\":\"7\",\"stdout\":\"\\\\u0000\"}";

        assertThat(ResultEnvelopeReader.parse(JOB, utf8(json)).json()).isEqualTo(json);
    }

    @Test
    @DisplayName("a missing job_id is SANDBOX_RESULT_JOB_MISMATCH")
    void jobIdMissingMismatch() {
        assertThatThrownBy(() -> ResultEnvelopeReader.parse(JOB, utf8("{\"status\":\"COMPLETED\"}")))
                .isInstanceOf(ResultJobMismatchException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"7", "null", "{}", "[\"7\"]", "true"})
    @DisplayName("a job_id that is not a JSON string is SANDBOX_RESULT_JOB_MISMATCH")
    void jobIdNotTextualMismatch(final String value) {
        assertThatThrownBy(() -> ResultEnvelopeReader.parse(JOB, utf8("{\"job_id\":" + value + "}")))
                .isInstanceOf(ResultJobMismatchException.class);
    }

    @Test
    @DisplayName("a job_id string different from the path id is SANDBOX_RESULT_JOB_MISMATCH")
    void jobIdOtherStringMismatch() {
        assertThatThrownBy(() -> ResultEnvelopeReader.parse(JOB, utf8("{\"job_id\":\"8\"}")))
                .isInstanceOf(ResultJobMismatchException.class);
    }

    @Test
    @DisplayName("exception messages carry neither the body nor the received job_id")
    void messagesDoNotLeak() {
        assertThatThrownBy(() -> ResultEnvelopeReader.parse(JOB, utf8("{\"job_id\":\"SECRET-99\"}")))
                .isInstanceOf(ResultJobMismatchException.class)
                .message().doesNotContain("SECRET-99");
        assertThatThrownBy(() -> ResultEnvelopeReader.parse(JOB, utf8("SECRET-BODY")))
                .isInstanceOf(InvalidAgentResultException.class)
                .message().doesNotContain("SECRET-BODY");
    }

    @Test
    @DisplayName("a valid envelope returns its JSON text untouched")
    void okReturnsJson() {
        final String json = "{\"job_id\":\"7\",\"status\":\"COMPLETED\",\"nombre\":\"ñandú\"}";

        assertThat(ResultEnvelopeReader.parse(JOB, utf8(json)).json()).isEqualTo(json);
    }
}
