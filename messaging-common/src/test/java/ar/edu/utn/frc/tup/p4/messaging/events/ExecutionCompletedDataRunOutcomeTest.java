package ar.edu.utn.frc.tup.p4.messaging.events;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@code run_number} y {@code outcome} en el evento {@code ExecutionCompleted} (HU-12.2-T3, D51 y D57).
 * Son aditivos: sin ellos el evento sale idéntico al de hoy.
 */
class ExecutionCompletedDataRunOutcomeTest {

    private static final String EXECUTION_ID = "550e8400-e29b-41d4-a716-446655440000";
    private static final String IDEMPOTENCY_KEY = "submission-123:1";
    private static final String STUDENT_ID = "student-42";
    private static final String COURSE_ID = "course-101";
    private static final String PROFILE_ID = "java21-junit";
    private static final String FINISHED_AT = "2026-10-06T18:00:00Z";
    private static final String ATTEMPT_ID = "attempt-7";
    private static final String SHA = "3f9a1c2e4b5d6f708192a3b4c5d6e7f809102132";

    /** Misma configuración que el mapper de {@code MappersConfig}, que usa el relay del outbox. */
    private final ObjectMapper mapper = new ObjectMapper();

    private static ExecutionCompletedData.Score score() {
        return new ExecutionCompletedData.Score(new BigDecimal("87.50"), new BigDecimal("100"));
    }

    private static ExecutionCompletedData data(final String status, final ExecutionCompletedData.Score score,
                                               final Integer runNumber, final String outcome) {
        return new ExecutionCompletedData(EXECUTION_ID, IDEMPOTENCY_KEY, STUDENT_ID, COURSE_ID, status,
                PROFILE_ID, FINISHED_AT, ATTEMPT_ID, SHA, score, null, null, null, runNumber, outcome, null);
    }

    @Test
    @DisplayName("un evento calificado lleva run_number y outcome GRADED en el payload")
    void gradedEventCarriesRunNumberAndOutcome() {
        final JsonNode json = mapper.valueToTree(
                ExecutionCompletedPayload.from(data("COMPLETED", score(), 2, "GRADED")));

        assertThat(json.get("run_number").asInt()).isEqualTo(2);
        assertThat(json.get("outcome").asText()).isEqualTo("GRADED");
    }

    @Test
    @DisplayName("run_number 0 (la corrida original) viaja, no se omite")
    void originalRunNumberIsSerialized() {
        final JsonNode json = mapper.valueToTree(
                ExecutionCompletedPayload.from(data("COMPLETED", score(), 0, "GRADED")));

        assertThat(json.has("run_number")).isTrue();
        assertThat(json.get("run_number").asInt()).isZero();
    }

    @Test
    @DisplayName("sin run_number ni outcome el payload no los incluye")
    void absentFieldsAreOmitted() {
        final JsonNode json = mapper.valueToTree(ExecutionCompletedPayload.from(new ExecutionCompletedData(
                EXECUTION_ID, IDEMPOTENCY_KEY, STUDENT_ID, COURSE_ID, "COMPLETED")));

        assertThat(json.has("run_number")).isFalse();
        assertThat(json.has("outcome")).isFalse();
    }

    @Test
    @DisplayName("el constructor previo a HU-12.2-T3 deja run_number y outcome nulos")
    void legacyConstructorLeavesNewFieldsNull() {
        final ExecutionCompletedData legacy = new ExecutionCompletedData(EXECUTION_ID, IDEMPOTENCY_KEY,
                STUDENT_ID, COURSE_ID, "INTERNAL_ERROR", PROFILE_ID, FINISHED_AT, ATTEMPT_ID, SHA, null,
                null, null, "invalid_grading_config");

        assertThat(legacy.runNumber()).isNull();
        assertThat(legacy.outcome()).isNull();
    }

    @Test
    @DisplayName("INTERNAL_ERROR con outcome ERROR se acepta")
    void internalErrorWithErrorOutcomeIsAccepted() {
        assertThat(data("INTERNAL_ERROR", null, 0, "ERROR").outcome()).isEqualTo("ERROR");
    }

    @Test
    @DisplayName("run_number negativo se rechaza")
    void rejectsNegativeRunNumber() {
        assertThatThrownBy(() -> data("COMPLETED", score(), -1, "GRADED"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("runNumber");
    }

    @Test
    @DisplayName("outcome fuera de la lista cerrada se rechaza")
    void rejectsUnknownOutcome() {
        assertThatThrownBy(() -> data("COMPLETED", score(), 0, "PASSED"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("outcome");
    }

    @ParameterizedTest
    @ValueSource(strings = {"COMPLETED", "TIMEOUT", "MEMORY_LIMIT"})
    @DisplayName("outcome ERROR solo puede venir con INTERNAL_ERROR")
    void rejectsErrorOutcomeWithoutInternalError(final String status) {
        assertThatThrownBy(() -> data(status, null, 0, "ERROR"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("ERROR");
    }

    @Test
    @DisplayName("INTERNAL_ERROR no puede llevar un outcome distinto de ERROR")
    void rejectsGradedOutcomeWithInternalError() {
        assertThatThrownBy(() -> data("INTERNAL_ERROR", null, 0, "NOT_APPLICABLE"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("ERROR");
    }

    @Test
    @DisplayName("GRADED sin puntaje se rechaza")
    void rejectsGradedWithoutScore() {
        assertThatThrownBy(() -> data("TIMEOUT", null, 0, "GRADED"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("GRADED");
    }
}
