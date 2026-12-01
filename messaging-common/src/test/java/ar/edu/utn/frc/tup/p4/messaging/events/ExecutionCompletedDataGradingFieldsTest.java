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
 * Campos del camino nuevo (repo + sha) en el payload de {@code ExecutionCompleted} (HU-7.1-T2).
 * Son aditivos: un evento del camino actual ({@code files[]}) tiene que salir idéntico al de hoy.
 */
class ExecutionCompletedDataGradingFieldsTest {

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

    private static ExecutionCompletedData.Score score(final String earned, final String max) {
        return new ExecutionCompletedData.Score(new BigDecimal(earned), new BigDecimal(max));
    }

    private static ExecutionCompletedData newPath(final String attemptId, final String sha,
                                                  final ExecutionCompletedData.Score score) {
        return new ExecutionCompletedData(EXECUTION_ID, IDEMPOTENCY_KEY, STUDENT_ID, COURSE_ID, "COMPLETED",
                PROFILE_ID, FINISHED_AT, attemptId, sha, score);
    }

    @Test
    @DisplayName("Un evento del camino actual serializa exactamente los mismos bytes que antes de HU-7.1")
    void legacyPayloadIsByteIdentical() throws Exception {
        final ExecutionCompletedData legacy = new ExecutionCompletedData(
                EXECUTION_ID, IDEMPOTENCY_KEY, STUDENT_ID, COURSE_ID, "COMPLETED", PROFILE_ID, FINISHED_AT);

        assertThat(mapper.writeValueAsString(legacy)).isEqualTo(
                "{\"executionId\":\"" + EXECUTION_ID + "\",\"idempotencyKey\":\"" + IDEMPOTENCY_KEY
                        + "\",\"studentId\":\"" + STUDENT_ID + "\",\"courseId\":\"" + COURSE_ID
                        + "\",\"status\":\"COMPLETED\",\"profileId\":\"" + PROFILE_ID
                        + "\",\"finishedAt\":\"" + FINISHED_AT + "\"}");
        assertThat(legacy.attemptId()).isNull();
        assertThat(legacy.sha()).isNull();
        assertThat(legacy.score()).isNull();
    }

    @Test
    @DisplayName("Un evento del camino nuevo agrega attemptId, sha y score { earned, max } en camelCase")
    void newPathAddsFieldsInCamelCase() throws Exception {
        final String json = mapper.writeValueAsString(newPath(ATTEMPT_ID, SHA, score("87.50", "100")));

        assertThat(json).endsWith(",\"attemptId\":\"" + ATTEMPT_ID + "\",\"sha\":\"" + SHA
                + "\",\"score\":{\"earned\":87.50,\"max\":100}}");
        assertThat(json).doesNotContain("attempt_id");
    }

    @Test
    @DisplayName("El camino nuevo puede no traer score (falla de infraestructura: no hay puntaje)")
    void newPathWithoutScoreOmitsIt() {
        final JsonNode data = mapper.valueToTree(new ExecutionCompletedData(EXECUTION_ID, IDEMPOTENCY_KEY,
                STUDENT_ID, COURSE_ID, "INTERNAL_ERROR", PROFILE_ID, FINISHED_AT, ATTEMPT_ID, SHA, null));

        assertThat(data.has("attemptId")).isTrue();
        assertThat(data.has("sha")).isTrue();
        assertThat(data.has("score")).isFalse();
    }

    @Test
    @DisplayName("El evento ampliado vuelve igual al deserializarlo, como lo hace el relay del outbox")
    void newPathRoundTripsThroughTheEnvelope() throws Exception {
        final ExecutionCompletedEvent event = ExecutionCompletedEvent.create(
                newPath(ATTEMPT_ID, SHA, score("87.50", "100")));

        final ExecutionCompletedEvent read = mapper.readValue(
                mapper.writeValueAsString(event), ExecutionCompletedEvent.class);

        assertThat(read).isEqualTo(event);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "",
            "3f9a1c2e",
            "3F9A1C2E4B5D6F708192A3B4C5D6E7F809102132",
            "3f9a1c2e4b5d6f708192a3b4c5d6e7f80910213",
            "3f9a1c2e4b5d6f708192a3b4c5d6e7f8091021322",
            "zf9a1c2e4b5d6f708192a3b4c5d6e7f809102132"})
    @DisplayName("Rechaza un sha que no sea de 40 caracteres hexadecimales en minúscula")
    void rejectsInvalidSha(final String sha) {
        assertThatThrownBy(() -> newPath(ATTEMPT_ID, sha, null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("sha");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "   "})
    @DisplayName("Rechaza un attemptId en blanco")
    void rejectsBlankAttemptId(final String attemptId) {
        assertThatThrownBy(() -> newPath(attemptId, SHA, null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("attemptId");
    }

    @Test
    @DisplayName("attemptId y sha van juntos: uno sin el otro no identifica la entrega")
    void rejectsAttemptIdAndShaApart() {
        assertThatThrownBy(() -> newPath(ATTEMPT_ID, null, null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("attemptId y sha");
        assertThatThrownBy(() -> newPath(null, SHA, null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("attemptId y sha");
    }

    @Test
    @DisplayName("score solo existe en el camino nuevo: sin attemptId ni sha se rechaza")
    void rejectsScoreOnLegacyPath() {
        assertThatThrownBy(() -> newPath(null, null, score("10", "10")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("score");
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "87.5", "87.50", "87.500", "100"})
    @DisplayName("Acepta un puntaje entre 0 y max con hasta 2 decimales significativos")
    void acceptsValidScore(final String earned) {
        assertThat(score(earned, "100").earned()).isEqualByComparingTo(earned);
    }

    @Test
    @DisplayName("Rechaza earned o max nulos")
    void rejectsNullScoreParts() {
        final BigDecimal ten = BigDecimal.TEN;
        assertThatThrownBy(() -> new ExecutionCompletedData.Score(null, ten))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("earned");
        assertThatThrownBy(() -> new ExecutionCompletedData.Score(ten, null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("max");
    }

    @Test
    @DisplayName("Rechaza un puntaje fuera de rango: negativo, max no positivo o earned mayor que max")
    void rejectsOutOfRangeScore() {
        assertThatThrownBy(() -> score("-0.01", "100"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("earned");
        assertThatThrownBy(() -> score("0", "0"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("max");
        assertThatThrownBy(() -> score("100.01", "100"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("earned no puede superar max");
    }

    @Test
    @DisplayName("Rechaza un puntaje con más de 2 decimales: la nota se redondea antes de publicarla")
    void rejectsMoreThanTwoDecimals() {
        assertThatThrownBy(() -> score("87.505", "100"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("2 decimales");
        assertThatThrownBy(() -> score("10", "100.001"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("2 decimales");
    }

    @Test
    @DisplayName("failureCause solo se permite cuando status es INTERNAL_ERROR")
    void rejectsFailureCauseWhenStatusIsNotInternalError() {
        assertThatThrownBy(() -> new ExecutionCompletedData(EXECUTION_ID, IDEMPOTENCY_KEY,
                STUDENT_ID, COURSE_ID, "COMPLETED", PROFILE_ID, FINISHED_AT, ATTEMPT_ID, SHA, null,
                null, null, "invalid_grading_config"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("failureCause solo puede venir cuando status es INTERNAL_ERROR");
    }

    @Test
    @DisplayName("failureCause se acepta cuando status es INTERNAL_ERROR")
    void acceptsFailureCauseWhenStatusIsInternalError() {
        ExecutionCompletedData data = new ExecutionCompletedData(EXECUTION_ID, IDEMPOTENCY_KEY,
                STUDENT_ID, COURSE_ID, "INTERNAL_ERROR", PROFILE_ID, FINISHED_AT, ATTEMPT_ID, SHA, null,
                null, null, "invalid_grading_config");
        assertThat(data.failureCause()).isEqualTo("invalid_grading_config");
    }

    @Test
    @DisplayName("Rechaza un status nulo con IllegalArgumentException")
    void rejectsNullStatus() {
        assertThatThrownBy(() -> new ExecutionCompletedData(
                EXECUTION_ID, IDEMPOTENCY_KEY, STUDENT_ID, COURSE_ID, null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("status debe ser un estado terminal válido");
    }

    @Test
    @DisplayName("Preserva caracteres Unicode (tildes, eñes, símbolos) sin corrupción en el round-trip JSON")
    void preservesUnicodeAcrossJsonRoundTrip() throws Exception {
        final String unicodeStudent = "estudiante-pérez-ñandú-123";
        final String unicodeCourse = "curso-programación-αβγ";
        final String unicodeIdempotency = "key-⚡-entrega";
        final String unicodeCause = "falló: compilación interrumpida (señal 9)";

        final ExecutionCompletedData original = new ExecutionCompletedData(
                EXECUTION_ID, unicodeIdempotency, unicodeStudent, unicodeCourse,
                "INTERNAL_ERROR", PROFILE_ID, FINISHED_AT, ATTEMPT_ID, SHA, null,
                null, null, unicodeCause, 0, "ERROR");

        final ExecutionCompletedEvent event = ExecutionCompletedEvent.create(original);
        final String json = mapper.writeValueAsString(event);
        final ExecutionCompletedEvent read = mapper.readValue(json, ExecutionCompletedEvent.class);

        assertThat(read.data().studentId()).isEqualTo(unicodeStudent);
        assertThat(read.data().courseId()).isEqualTo(unicodeCourse);
        assertThat(read.data().idempotencyKey()).isEqualTo(unicodeIdempotency);
        assertThat(read.data().failureCause()).isEqualTo(unicodeCause);
    }

    @Test
    @DisplayName("Compatibilidad hacia atrás: un evento v1 sin campos agregados deserializa y produce payload válido")
    void backwardCompatibilityV1EventDeserializesAndEmitsValidMinimalPayload() throws Exception {
        final String v1Json = "{"
                + "\"specversion\":\"1.0\","
                + "\"id\":\"" + EXECUTION_ID + "\","
                + "\"source\":\"/services/ms-sandbox\","
                + "\"type\":\"" + PlatformEventsTopology.EVENT_TYPE_V1 + "\","
                + "\"time\":\"" + FINISHED_AT + "\","
                + "\"datacontenttype\":\"application/json\","
                + "\"data\":{"
                + "\"executionId\":\"" + EXECUTION_ID + "\","
                + "\"idempotencyKey\":\"" + IDEMPOTENCY_KEY + "\","
                + "\"studentId\":\"" + STUDENT_ID + "\","
                + "\"courseId\":\"" + COURSE_ID + "\","
                + "\"status\":\"COMPLETED\""
                + "}"
                + "}";

        final ExecutionCompletedEvent event = mapper.readValue(v1Json, ExecutionCompletedEvent.class);
        final ExecutionCompletedData data = event.data();

        assertThat(data.executionId()).isEqualTo(EXECUTION_ID);
        assertThat(data.idempotencyKey()).isEqualTo(IDEMPOTENCY_KEY);
        assertThat(data.studentId()).isEqualTo(STUDENT_ID);
        assertThat(data.courseId()).isEqualTo(COURSE_ID);
        assertThat(data.status()).isEqualTo("COMPLETED");
        assertThat(data.attemptId()).isNull();
        assertThat(data.sha()).isNull();
        assertThat(data.score()).isNull();
        assertThat(data.runnerImageDigest()).isNull();
        assertThat(data.executorKind()).isNull();
        assertThat(data.failureCause()).isNull();
        assertThat(data.runNumber()).isNull();
        assertThat(data.outcome()).isNull();

        final ExecutionCompletedPayload wirePayload = ExecutionCompletedPayload.from(data);
        final String wireJson = mapper.writeValueAsString(wirePayload);

        final String expected = "{\"execution_id\":\"" + EXECUTION_ID + "\","
                + "\"idempotency_key\":\"" + IDEMPOTENCY_KEY + "\",\"student_id\":\"" + STUDENT_ID + "\","
                + "\"course_id\":\"" + COURSE_ID + "\",\"status\":\"COMPLETED\"}";
        assertThat(wireJson).isEqualTo(expected);
    }

    @Test
    @DisplayName("Acepta valores límite de Score: max mínimo positivo y earned exactamente igual a max")
    void acceptsBoundaryScoreValues() {
        final ExecutionCompletedData.Score minPositive = new ExecutionCompletedData.Score(
                new BigDecimal("0.00"), new BigDecimal("0.01"));
        assertThat(minPositive.earned()).isEqualByComparingTo("0.00");
        assertThat(minPositive.max()).isEqualByComparingTo("0.01");

        final ExecutionCompletedData.Score fullMarks = new ExecutionCompletedData.Score(
                new BigDecimal("100.00"), new BigDecimal("100.00"));
        assertThat(fullMarks.earned()).isEqualByComparingTo(fullMarks.max());
    }
}
