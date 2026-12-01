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
 * Pruebas unitarias de los campos runnerImageDigest y executorKind en {@link ExecutionCompletedData}
 * y {@link ExecutionCompletedPayload} (Issue #396).
 * Abarca caso promedio, casos borde y casos de error.
 */
class ExecutionCompletedDataRunnerFieldsTest {

    private static final String EXECUTION_ID = "550e8400-e29b-41d4-a716-446655440000";
    private static final String IDEMPOTENCY_KEY = "submission-123:1";
    private static final String STUDENT_ID = "student-42";
    private static final String COURSE_ID = "course-101";
    private static final String PROFILE_ID = "java21-junit";
    private static final String FINISHED_AT = "2026-10-06T18:00:00Z";
    private static final String ATTEMPT_ID = "attempt-7";
    private static final String SHA = "3f9a1c2e4b5d6f708192a3b4c5d6e7f809102132";
    private static final String VALID_RUNNER_IMAGE =
            "ghcr.io/lautarogperez/ms-sandbox-java21-runner@sha256:ebc3624fd58a40d7fb4a5d7b3f41eedd8cf4017e11ea2a5ec959efda2f93442d";

    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    @DisplayName("Caso promedio: serializa runnerImageDigest y executorKind en camelCase en ExecutionCompletedData")
    void serializesRunnerFieldsInCamelCase() throws Exception {
        final ExecutionCompletedData data = new ExecutionCompletedData(
                EXECUTION_ID, IDEMPOTENCY_KEY, STUDENT_ID, COURSE_ID, "COMPLETED",
                PROFILE_ID, FINISHED_AT, ATTEMPT_ID, SHA,
                new ExecutionCompletedData.Score(new BigDecimal("100"), new BigDecimal("100")),
                VALID_RUNNER_IMAGE, "GITHUB_ACTIONS");

        final String json = mapper.writeValueAsString(data);

        assertThat(json).contains("\"runnerImageDigest\":\"" + VALID_RUNNER_IMAGE + "\"");
        assertThat(json).contains("\"executorKind\":\"GITHUB_ACTIONS\"");
        assertThat(json).doesNotContain("runner_image_digest");
        assertThat(json).doesNotContain("executor_kind");
    }

    @Test
    @DisplayName("Caso borde: omite runnerImageDigest y executorKind cuando son nulos")
    void omitsRunnerFieldsWhenNull() throws Exception {
        final ExecutionCompletedData data = new ExecutionCompletedData(
                EXECUTION_ID, IDEMPOTENCY_KEY, STUDENT_ID, COURSE_ID, "COMPLETED",
                PROFILE_ID, FINISHED_AT, ATTEMPT_ID, SHA, null, null, null);

        final String json = mapper.writeValueAsString(data);

        assertThat(json).doesNotContain("runnerImageDigest");
        assertThat(json).doesNotContain("executorKind");
    }

    @Test
    @DisplayName("Caso borde: serializa solo runnerImageDigest si executorKind es nulo")
    void serializesOnlyRunnerImageDigest() throws Exception {
        final ExecutionCompletedData data = new ExecutionCompletedData(
                EXECUTION_ID, IDEMPOTENCY_KEY, STUDENT_ID, COURSE_ID, "COMPLETED",
                PROFILE_ID, FINISHED_AT, ATTEMPT_ID, SHA, null,
                VALID_RUNNER_IMAGE, null);

        final String json = mapper.writeValueAsString(data);

        assertThat(json).contains("\"runnerImageDigest\":\"" + VALID_RUNNER_IMAGE + "\"");
        assertThat(json).doesNotContain("executorKind");
    }

    @Test
    @DisplayName("Caso borde: serializa solo executorKind si runnerImageDigest es nulo")
    void serializesOnlyExecutorKind() throws Exception {
        final ExecutionCompletedData data = new ExecutionCompletedData(
                EXECUTION_ID, IDEMPOTENCY_KEY, STUDENT_ID, COURSE_ID, "COMPLETED",
                PROFILE_ID, FINISHED_AT, ATTEMPT_ID, SHA, null,
                null, "JENKINS");

        final String json = mapper.writeValueAsString(data);

        assertThat(json).doesNotContain("runnerImageDigest");
        assertThat(json).contains("\"executorKind\":\"JENKINS\"");
    }

    @ParameterizedTest
    @ValueSource(strings = {"GITHUB_ACTIONS", "JENKINS", "LOCAL_DOCKER"})
    @DisplayName("Acepta todos los valores válidos de ExecutorKind")
    void acceptsAllValidExecutorKinds(final String kind) {
        final ExecutionCompletedData data = new ExecutionCompletedData(
                EXECUTION_ID, IDEMPOTENCY_KEY, STUDENT_ID, COURSE_ID, "COMPLETED",
                PROFILE_ID, FINISHED_AT, null, null, null,
                VALID_RUNNER_IMAGE, kind);

        assertThat(data.executorKind()).isEqualTo(kind);
    }

    @Test
    @DisplayName("Caso de error: rechaza executorKind desconocido o no permitido")
    void rejectsInvalidExecutorKind() {
        assertThatThrownBy(() -> new ExecutionCompletedData(
                EXECUTION_ID, IDEMPOTENCY_KEY, STUDENT_ID, COURSE_ID, "COMPLETED",
                PROFILE_ID, FINISHED_AT, null, null, null,
                VALID_RUNNER_IMAGE, "KUBERNETES"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("executorKind");
    }

    @Test
    @DisplayName("Caso de error: rechaza executorKind en blanco")
    void rejectsBlankExecutorKind() {
        assertThatThrownBy(() -> new ExecutionCompletedData(
                EXECUTION_ID, IDEMPOTENCY_KEY, STUDENT_ID, COURSE_ID, "COMPLETED",
                PROFILE_ID, FINISHED_AT, null, null, null,
                VALID_RUNNER_IMAGE, "   "))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("executorKind");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "",
            "   ",
            "ghcr.io/runner:latest",
            "runner@sha256:1234",
            "ghcr.io/runner@sha256:ZZZZZZZZZZZZZZZZZZZZZZZZZZZZZZZZZZZZZZZZZZZZZZZZZZZZZZZZZZZZZZZZ",
            "ghcr.io/runner@sha256:ebc3624fd58a40d7fb4a5d7b3f41eedd8cf4017e11ea2a5ec959efda2f93442"
    })
    @DisplayName("Caso de error: rechaza runnerImageDigest sin formato fijado sha256 con 64 hex minúscula")
    void rejectsInvalidRunnerImageDigest(final String image) {
        assertThatThrownBy(() -> new ExecutionCompletedData(
                EXECUTION_ID, IDEMPOTENCY_KEY, STUDENT_ID, COURSE_ID, "COMPLETED",
                PROFILE_ID, FINISHED_AT, null, null, null,
                image, "JENKINS"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("runnerImageDigest");
    }

    @Test
    @DisplayName("Round-trip: el evento con runnerImageDigest y executorKind se deserializa idéntico")
    void roundTripsThroughEvent() throws Exception {
        final ExecutionCompletedData data = new ExecutionCompletedData(
                EXECUTION_ID, IDEMPOTENCY_KEY, STUDENT_ID, COURSE_ID, "COMPLETED",
                PROFILE_ID, FINISHED_AT, ATTEMPT_ID, SHA, null,
                VALID_RUNNER_IMAGE, "LOCAL_DOCKER");
        final ExecutionCompletedEvent event = ExecutionCompletedEvent.create(data);

        final String serialized = mapper.writeValueAsString(event);
        final ExecutionCompletedEvent deserialized = mapper.readValue(serialized, ExecutionCompletedEvent.class);

        assertThat(deserialized.data().runnerImageDigest()).isEqualTo(VALID_RUNNER_IMAGE);
        assertThat(deserialized.data().executorKind()).isEqualTo("LOCAL_DOCKER");
        assertThat(deserialized).isEqualTo(event);
    }

    @Test
    @DisplayName("Caso promedio wire: ExecutionCompletedPayload serializa runner_image_digest y executor_kind en snake_case plano")
    void payloadSerializesSnakeCaseKeys() throws Exception {
        final ExecutionCompletedData data = new ExecutionCompletedData(
                EXECUTION_ID, IDEMPOTENCY_KEY, STUDENT_ID, COURSE_ID, "COMPLETED",
                PROFILE_ID, FINISHED_AT, ATTEMPT_ID, SHA, null,
                VALID_RUNNER_IMAGE, "GITHUB_ACTIONS");

        final ExecutionCompletedPayload payload = ExecutionCompletedPayload.from(data);
        final JsonNode tree = mapper.valueToTree(payload);

        assertThat(tree.has("runner_image_digest")).isTrue();
        assertThat(tree.get("runner_image_digest").asText()).isEqualTo(VALID_RUNNER_IMAGE);
        assertThat(tree.has("executor_kind")).isTrue();
        assertThat(tree.get("executor_kind").asText()).isEqualTo("GITHUB_ACTIONS");
    }

    @Test
    @DisplayName("Caso borde wire: ExecutionCompletedPayload omite runner_image_digest y executor_kind si son nulos")
    void payloadOmitsNullRunnerFields() {
        final ExecutionCompletedData data = new ExecutionCompletedData(
                EXECUTION_ID, IDEMPOTENCY_KEY, STUDENT_ID, COURSE_ID, "COMPLETED",
                PROFILE_ID, FINISHED_AT, ATTEMPT_ID, SHA, null, null, null);

        final ExecutionCompletedPayload payload = ExecutionCompletedPayload.from(data);
        final JsonNode tree = mapper.valueToTree(payload);

        assertThat(tree.has("runner_image_digest")).isFalse();
        assertThat(tree.has("executor_kind")).isFalse();
    }

    @Test
    @DisplayName("HU-12.3-T2: tool_version viaja en el payload junto a runner_image_digest")
    void payloadCarriesToolVersionNextToTheDigest() {
        final ExecutionCompletedData data = new ExecutionCompletedData(
                EXECUTION_ID, IDEMPOTENCY_KEY, STUDENT_ID, COURSE_ID, "COMPLETED",
                PROFILE_ID, FINISHED_AT, ATTEMPT_ID, SHA, null, VALID_RUNNER_IMAGE, null, null, 0, null, "1.2.2");

        final JsonNode tree = mapper.valueToTree(ExecutionCompletedPayload.from(data));

        assertThat(tree.get("tool_version").asText()).isEqualTo("1.2.2");
        assertThat(tree.get("runner_image_digest").asText()).isEqualTo(VALID_RUNNER_IMAGE);
    }

    @Test
    @DisplayName("HU-12.3-T2: tool_version solo, sin los otros metadatos del run, igual se publica")
    void payloadCarriesToolVersionAlone() {
        final ExecutionCompletedData data = new ExecutionCompletedData(
                EXECUTION_ID, IDEMPOTENCY_KEY, STUDENT_ID, COURSE_ID, "COMPLETED",
                null, null, null, null, null, null, null, null, null, null, "1.2.2");

        final JsonNode tree = mapper.valueToTree(ExecutionCompletedPayload.from(data));

        assertThat(tree.get("tool_version").asText()).isEqualTo("1.2.2");
    }

    @Test
    @DisplayName("HU-12.3-T2: sin tool_version el payload no lo incluye")
    void payloadOmitsNullToolVersion() {
        final ExecutionCompletedData data = new ExecutionCompletedData(
                EXECUTION_ID, IDEMPOTENCY_KEY, STUDENT_ID, COURSE_ID, "COMPLETED",
                PROFILE_ID, FINISHED_AT, ATTEMPT_ID, SHA, null, VALID_RUNNER_IMAGE, null);

        assertThat(mapper.valueToTree(ExecutionCompletedPayload.from(data)).has("tool_version")).isFalse();
        assertThat(data.toolVersion()).isNull();
    }

    @Test
    @DisplayName("HU-12.3-T2: un tool_version en blanco se rechaza")
    void rejectsBlankToolVersion() {
        assertThatThrownBy(() -> new ExecutionCompletedData(
                EXECUTION_ID, IDEMPOTENCY_KEY, STUDENT_ID, COURSE_ID, "COMPLETED",
                null, null, null, null, null, null, null, null, null, null, " "))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("toolVersion");
    }
}
