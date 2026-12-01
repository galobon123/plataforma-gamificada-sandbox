package ar.edu.utn.frc.tup.p4.messaging.events;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.networknt.schema.JsonSchema;
import com.networknt.schema.JsonSchemaFactory;
import com.networknt.schema.SpecVersion;
import com.networknt.schema.ValidationMessage;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Valida que el evento {@code ExecutionCompleted} serializado con el {@code ObjectMapper} real
 * del camino Kafka cumple el esquema JSON publicado en
 * {@code doc-sandbox/arquitectura/events/execution-completed.v1.json}.
 *
 * <p>El test lee la fuente de verdad desde {@code doc-sandbox} (no una copia editada a mano)
 * y cubre payloads con y sin {@code attemptId}, {@code sha}, {@code score}, {@code run}
 * y {@code grading}, más un {@code profile_id} {@code foo-bar} válido por el patrón
 * del catálogo dinámico ({@code ^[a-z0-9][a-z0-9-]*$}).</p>
 */
class ExecutionCompletedSchemaContractTest {

    private static final ObjectMapper KAFKA_MAPPER = createKafkaMapper();
    private static final JsonSchemaFactory SCHEMA_FACTORY = JsonSchemaFactory.getInstance(SpecVersion.VersionFlag.V202012);
    private static final JsonSchema SCHEMA = loadSchema();

    /** Same configuration as the {@code ObjectMapper} bean the outbox relay serializes with (MappersConfig). */
    private static ObjectMapper createKafkaMapper() {
        final ObjectMapper mapper = new ObjectMapper();
        mapper.registerModule(new JavaTimeModule());
        return mapper;
    }

    private static JsonSchema loadSchema() {
        final Path schemaPath = fromRepoRoot("doc-sandbox/arquitectura/events/execution-completed.v1.json");
        try {
            return SCHEMA_FACTORY.getSchema(Files.readString(schemaPath));
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot read " + schemaPath, e);
        }
    }

    private static Path fromRepoRoot(final String relative) {
        final Path fromModule = Path.of("..", relative);
        return Files.exists(fromModule) ? fromModule : Path.of(relative);
    }

    @Test
    @DisplayName("payload mínimo (solo campos obligatorios) valida contra el esquema")
    void minimalPayloadValidates() {
        final ExecutionCompletedData data = new ExecutionCompletedData(
                "11111111-1111-4111-8111-111111111111", "idem-1", "student-1", "course-1", "COMPLETED");

        final JsonNode envelope = serializeEnvelope(data);

        final Set<ValidationMessage> errors = SCHEMA.validate(envelope);
        assertThat(errors).as("esquema rechazó payload mínimo: %s", errors).isEmpty();
    }

    @Test
    @DisplayName("payload con run (profile_id, finished_at) valida contra el esquema")
    void payloadWithRunValidates() {
        final ExecutionCompletedData data = new ExecutionCompletedData(
                "11111111-1111-4111-8111-111111111111", "idem-2", "student-2", "course-2", "COMPLETED",
                "java21-junit", "2026-10-21T10:00:00Z");

        final JsonNode envelope = serializeEnvelope(data);

        final Set<ValidationMessage> errors = SCHEMA.validate(envelope);
        assertThat(errors).as("esquema rechazó payload con run: %s", errors).isEmpty();
    }

    @Test
    @DisplayName("payload con grading (attempt_id, sha, score) valida contra el esquema")
    void payloadWithGradingValidates() {
        final ExecutionCompletedData data = new ExecutionCompletedData(
                "11111111-1111-4111-8111-111111111111", "idem-3", "student-3", "course-3", "COMPLETED",
                "java21-junit", "2026-10-21T10:00:00Z",
                "attempt-1", "3f9a1c2e4b5d6f708192a3b4c5d6e7f809102132",
                new ExecutionCompletedData.Score(new BigDecimal("87.50"), new BigDecimal("100")));

        final JsonNode envelope = serializeEnvelope(data);

        final Set<ValidationMessage> errors = SCHEMA.validate(envelope);
        assertThat(errors).as("esquema rechazó payload con grading: %s", errors).isEmpty();
    }

    @Test
    @DisplayName("payload con grading pero sin score (falla de infra) valida contra el esquema")
    void payloadWithGradingNoScoreValidates() {
        final ExecutionCompletedData data = new ExecutionCompletedData(
                "11111111-1111-4111-8111-111111111111", "idem-4", "student-4", "course-4", "INTERNAL_ERROR",
                "java21-junit", "2026-10-21T10:00:00Z",
                "attempt-2", "3f9a1c2e4b5d6f708192a3b4c5d6e7f809102132",
                null);

        final JsonNode envelope = serializeEnvelope(data);

        final Set<ValidationMessage> errors = SCHEMA.validate(envelope);
        assertThat(errors).as("esquema rechazó payload con grading sin score: %s", errors).isEmpty();
    }

    @Test
    @DisplayName("payload con profile_id foo-bar (patrón catálogo dinámico) valida contra el esquema")
    void customProfileIdValidates() {
        final ExecutionCompletedData data = new ExecutionCompletedData(
                "11111111-1111-4111-8111-111111111111", "idem-5", "student-5", "course-5", "COMPLETED",
                "foo-bar", "2026-10-21T10:00:00Z");

        final JsonNode envelope = serializeEnvelope(data);

        final Set<ValidationMessage> errors = SCHEMA.validate(envelope);
        assertThat(errors).as("esquema rechazó profile_id foo-bar: %s", errors).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"foo_bar", "UPPERCASE", "-startdash", "con espacio", ""})
    @DisplayName("un profile_id fuera del patrón del catálogo es rechazado por el esquema")
    void invalidProfileIdFailsValidation(final String profileId) {
        final ExecutionCompletedData data = new ExecutionCompletedData(
                "11111111-1111-4111-8111-111111111111", "idem-8", "student-8", "course-8", "COMPLETED",
                profileId, "2026-10-21T10:00:00Z");

        final JsonNode envelope = serializeEnvelope(data);

        final Set<ValidationMessage> errors = SCHEMA.validate(envelope);
        assertThat(errors).as("el esquema debería rechazar profile_id '%s'", profileId).isNotEmpty();
    }

    @Test
    @DisplayName("payload con runner_image_digest y executor_kind valida contra el esquema")
    void payloadWithRunnerMetadataValidates() {
        final ExecutionCompletedData data = new ExecutionCompletedData(
                "11111111-1111-4111-8111-111111111111", "idem-6", "student-6", "course-6", "COMPLETED",
                "java21-junit", "2026-10-21T10:00:00Z",
                "attempt-3", "3f9a1c2e4b5d6f708192a3b4c5d6e7f809102132",
                new ExecutionCompletedData.Score(new BigDecimal("90.00"), new BigDecimal("100")),
                "ghcr.io/lautarogperez/ms-sandbox-java21-runner@sha256:ebc3624fd58a40d7fb4a5d7b3f41eedd8cf4017e11ea2a5ec959efda2f93442d",
                "GITHUB_ACTIONS");

        final JsonNode envelope = serializeEnvelope(data);

        final Set<ValidationMessage> errors = SCHEMA.validate(envelope);
        assertThat(errors).as("esquema rechazó payload con metadatos de runner: %s", errors).isEmpty();
    }

    @Test
    @DisplayName("payload con failure_cause valida contra el esquema")
    void payloadWithFailureCauseValidates() {
        final ExecutionCompletedData data = new ExecutionCompletedData(
                "11111111-1111-4111-8111-111111111111", "idem-9", "student-9", "course-9", "INTERNAL_ERROR",
                "java21-junit", "2026-10-21T10:00:00Z",
                "attempt-4", "3f9a1c2e4b5d6f708192a3b4c5d6e7f809102132",
                null, null, null, "invalid_grading_config");

        final JsonNode envelope = serializeEnvelope(data);

        final Set<ValidationMessage> errors = SCHEMA.validate(envelope);
        assertThat(errors).as("esquema rechazó payload con failure_cause: %s", errors).isEmpty();
    }

    @Test
    @DisplayName("payload con run_number y outcome valida contra el esquema (HU-12.2-T3)")
    void payloadWithRunNumberAndOutcomeValidates() {
        final ExecutionCompletedData data = new ExecutionCompletedData(
                "11111111-1111-4111-8111-111111111111", "idem-10", "student-10", "course-10", "COMPLETED",
                "java21-junit", "2026-10-21T10:00:00Z",
                "attempt-5", "3f9a1c2e4b5d6f708192a3b4c5d6e7f809102132",
                new ExecutionCompletedData.Score(new BigDecimal("87.50"), new BigDecimal("100")),
                null, null, null, 1, "GRADED", null);

        final JsonNode envelope = serializeEnvelope(data);

        final Set<ValidationMessage> errors = SCHEMA.validate(envelope);
        assertThat(errors).as("esquema rechazó payload con run_number y outcome: %s", errors).isEmpty();
    }

    @Test
    @DisplayName("payload con outcome ERROR valida contra el esquema (HU-12.2-T3)")
    void payloadWithErrorOutcomeValidates() {
        final ExecutionCompletedData data = new ExecutionCompletedData(
                "11111111-1111-4111-8111-111111111111", "idem-13", "student-13", "course-13", "INTERNAL_ERROR",
                "java21-junit", "2026-10-21T10:00:00Z",
                "attempt-6", "3f9a1c2e4b5d6f708192a3b4c5d6e7f809102132",
                null, null, null, "download_failed", 0, "ERROR", null);

        final Set<ValidationMessage> errors = SCHEMA.validate(serializeEnvelope(data));
        assertThat(errors).as("esquema rechazó payload con outcome ERROR: %s", errors).isEmpty();
    }

    @Test
    @DisplayName("payload con outcome NOT_APPLICABLE valida contra el esquema (reservado, HU-12.2-T3)")
    void payloadWithNotApplicableOutcomeValidates() {
        final ExecutionCompletedData data = new ExecutionCompletedData(
                "11111111-1111-4111-8111-111111111111", "idem-14", "student-14", "course-14", "COMPLETED",
                "java21-junit", "2026-10-21T10:00:00Z",
                "attempt-8", "3f9a1c2e4b5d6f708192a3b4c5d6e7f809102132",
                null, null, null, null, 0, "NOT_APPLICABLE", null);

        final Set<ValidationMessage> errors = SCHEMA.validate(serializeEnvelope(data));
        assertThat(errors).as("esquema rechazó payload con outcome NOT_APPLICABLE: %s", errors).isEmpty();
    }

    @Test
    @DisplayName("un outcome fuera de la lista cerrada hace fallar la validación")
    void unknownOutcomeFailsValidation() {
        final JsonNode envelope = serializeEnvelope(new ExecutionCompletedData(
                "11111111-1111-4111-8111-111111111111", "idem-11", "student-11", "course-11", "COMPLETED"));

        ((ObjectNode) envelope.get("payload")).put("outcome", "PASSED");

        assertThat(SCHEMA.validate(envelope)).as("outcome PASSED debería fallar").isNotEmpty();
    }

    @Test
    @DisplayName("un run_number negativo hace fallar la validación")
    void negativeRunNumberFailsValidation() {
        final JsonNode envelope = serializeEnvelope(new ExecutionCompletedData(
                "11111111-1111-4111-8111-111111111111", "idem-12", "student-12", "course-12", "COMPLETED"));

        ((ObjectNode) envelope.get("payload")).put("run_number", -1);

        assertThat(SCHEMA.validate(envelope)).as("run_number -1 debería fallar").isNotEmpty();
    }

    @Test
    @DisplayName("el esquema declara tool_version como string opcional (HU-12.3-T2)")
    void schemaDeclaresToolVersionAsOptionalString() throws IOException {
        final JsonNode schema = KAFKA_MAPPER.readTree(Files.readString(
                fromRepoRoot("doc-sandbox/arquitectura/events/execution-completed.v1.json")));
        final JsonNode payload = schema.at("/properties/payload");

        assertThat(payload.at("/properties/tool_version/type").asText()).isEqualTo("string");
        assertThat(payload.at("/required").toString()).doesNotContain("tool_version");
    }

    @Test
    @DisplayName("payload con tool_version y runner_image_digest valida; sin tool_version también (HU-12.3-T2)")
    void payloadWithAndWithoutToolVersionValidates() {
        final String digest = "ghcr.io/test/runner@sha256:" + "a".repeat(64);
        final ExecutionCompletedData with = new ExecutionCompletedData(
                "11111111-1111-4111-8111-111111111111", "idem-16", "student-16", "course-16", "COMPLETED",
                "java21-junit", "2026-10-21T10:00:00Z",
                "attempt-9", "3f9a1c2e4b5d6f708192a3b4c5d6e7f809102132",
                new ExecutionCompletedData.Score(new BigDecimal("87.50"), new BigDecimal("100")),
                digest, "GITHUB_ACTIONS", null, 0, "GRADED", "1.2.2");
        final ExecutionCompletedData without = new ExecutionCompletedData(
                "11111111-1111-4111-8111-111111111111", "idem-17", "student-17", "course-17", "COMPLETED",
                "java21-junit", "2026-10-21T10:00:00Z",
                "attempt-10", "3f9a1c2e4b5d6f708192a3b4c5d6e7f809102132",
                new ExecutionCompletedData.Score(new BigDecimal("87.50"), new BigDecimal("100")),
                digest, "GITHUB_ACTIONS", null, 0, "GRADED", null);

        final JsonNode withEnvelope = serializeEnvelope(with);
        final JsonNode withoutEnvelope = serializeEnvelope(without);

        assertThat(withEnvelope.at("/payload/tool_version").asText()).isEqualTo("1.2.2");
        assertThat(withoutEnvelope.at("/payload").has("tool_version")).isFalse();
        assertThat(SCHEMA.validate(withEnvelope)).isEmpty();
        assertThat(SCHEMA.validate(withoutEnvelope)).isEmpty();
    }

    @Test
    @DisplayName("un tool_version que no es string hace fallar la validación")
    void nonStringToolVersionFailsValidation() {
        final JsonNode envelope = serializeEnvelope(new ExecutionCompletedData(
                "11111111-1111-4111-8111-111111111111", "idem-15", "student-15", "course-15", "COMPLETED"));

        ((ObjectNode) envelope.get("payload")).put("tool_version", 7);

        assertThat(SCHEMA.validate(envelope)).as("tool_version numérico debería fallar").isNotEmpty();
    }

    @Test
    @DisplayName("renombrar una clave del payload hace fallar la validación")
    void renamedKeyFailsValidation() {
        final ExecutionCompletedData data = new ExecutionCompletedData(
                "11111111-1111-4111-8111-111111111111", "idem-7", "student-7", "course-7", "COMPLETED",
                "java21-junit", "2026-10-21T10:00:00Z");

        final JsonNode envelope = serializeEnvelope(data);

        // Mutación manual: renombrar execution_id a executionId (camelCase) en el payload
        final ObjectNode payload = (ObjectNode) envelope.get("payload");
        payload.remove("execution_id");
        payload.put("executionId", "11111111-1111-4111-8111-111111111111");

        final Set<ValidationMessage> errors = SCHEMA.validate(envelope);
        assertThat(errors).as("mutación camelCase debería fallar").isNotEmpty();
    }

    private JsonNode serializeEnvelope(final ExecutionCompletedData data) {
        final PlatformEventEnvelope<ExecutionCompletedPayload> envelope = new PlatformEventEnvelope<>(
                "7d2c5e1a-9b3f-4c8d-a1e2-3f4b5c6d7e8f",
                PlatformEventsTopology.PLATFORM_EVENT_TYPE,
                PlatformEventsTopology.PLATFORM_EVENT_VERSION,
                "2026-10-21T10:00:01Z",
                PlatformEventsTopology.DEFAULT_PRODUCER_ID,
                ExecutionCompletedPayload.from(data));
        return KAFKA_MAPPER.valueToTree(envelope);
    }
}
