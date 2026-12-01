package ar.edu.utn.frc.tup.p4.messaging.events;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ExecutionCompletedEventTest {

    private static final String VALID_EXECUTION_ID = "550e8400-e29b-41d4-a716-446655440000";
    private static final String VALID_IDEMPOTENCY_KEY = "submission-123:1";
    private static final String VALID_STUDENT_ID = "student-42";
    private static final String VALID_COURSE_ID = "course-101";

    @Test
    @DisplayName("Crea correctamente un evento CloudEvents 1.0 con la factory de conveniencia")
    void createsEventWithCanonicalDefaults() {
        ExecutionCompletedData data = new ExecutionCompletedData(
                VALID_EXECUTION_ID,
                VALID_IDEMPOTENCY_KEY,
                VALID_STUDENT_ID,
                VALID_COURSE_ID,
                "COMPLETED",
                "java21-junit",
                "2026-09-21T18:00:00Z"
        );

        ExecutionCompletedEvent event = ExecutionCompletedEvent.create(data);

        assertThat(event.specversion()).isEqualTo("1.0");
        assertThat(event.source()).isEqualTo("/services/ms-sandbox");
        assertThat(event.type()).isEqualTo("ar.edu.utn.frc.tup.p4.sandbox.execution.completed.v1");
        assertThat(event.datacontenttype()).isEqualTo("application/json");
        assertThat(event.dataschema()).isNull();
        assertThat(event.traceparent()).isNull();
        assertThat(event.data()).isEqualTo(data);
        assertThat(event.id()).isNotBlank();
        assertThat(event.time()).isNotBlank();
        assertThat(UUID.fromString(event.id())).isNotNull();
    }

    @Test
    @DisplayName("Permite asociar traceparent y dataschema para rastreo distribuido y validación de contrato")
    void createsEventWithTraceparentAndDataschema() {
        String traceparent = "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01";
        String dataschema = PlatformEventsTopology.SCHEMA_URI_V1;
        ExecutionCompletedData data = new ExecutionCompletedData(
                VALID_EXECUTION_ID,
                VALID_IDEMPOTENCY_KEY,
                VALID_STUDENT_ID,
                VALID_COURSE_ID,
                "TIMEOUT",
                "java21-pmd",
                null
        );

        ExecutionCompletedEvent event = ExecutionCompletedEvent.create(data, traceparent, dataschema);

        assertThat(event.traceparent()).isEqualTo(traceparent);
        assertThat(event.dataschema()).isEqualTo(dataschema);
        assertThat(event.data().status()).isEqualTo("TIMEOUT");
        assertThat(event.data().idempotencyKey()).isEqualTo(VALID_IDEMPOTENCY_KEY);
        assertThat(event.data().studentId()).isEqualTo(VALID_STUDENT_ID);
        assertThat(event.data().courseId()).isEqualTo(VALID_COURSE_ID);
    }

    @Test
    @DisplayName("Constructor de conveniencia de ExecutionCompletedData omite profileId y finishedAt")
    void convenienceConstructorLeavesOptionalsNull() {
        ExecutionCompletedData data = new ExecutionCompletedData(
                VALID_EXECUTION_ID,
                VALID_IDEMPOTENCY_KEY,
                VALID_STUDENT_ID,
                VALID_COURSE_ID,
                "INTERNAL_ERROR"
        );

        assertThat(data.profileId()).isNull();
        assertThat(data.finishedAt()).isNull();
        assertThat(data.status()).isEqualTo("INTERNAL_ERROR");
    }

    @ParameterizedTest
    @ValueSource(strings = {"COMPLETED", "TIMEOUT", "MEMORY_LIMIT", "INTERNAL_ERROR"})
    @DisplayName("Acepta todos los estados terminales válidos definidos en la HU-10")
    void acceptsAllTerminalStatuses(String status) {
        ExecutionCompletedData data = new ExecutionCompletedData(
                VALID_EXECUTION_ID, VALID_IDEMPOTENCY_KEY, VALID_STUDENT_ID, VALID_COURSE_ID, status);
        assertThat(data.status()).isEqualTo(status);
    }

    @ParameterizedTest
    @ValueSource(strings = {"QUEUED", "RUNNING", "CANCELLED", "UNKNOWN", "", "completed"})
    @DisplayName("Rechaza estados no terminales o cadenas arbitrarias")
    void rejectsNonTerminalStatuses(String status) {
        assertThatThrownBy(() -> new ExecutionCompletedData(
                VALID_EXECUTION_ID, VALID_IDEMPOTENCY_KEY, VALID_STUDENT_ID, VALID_COURSE_ID, status))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("status debe ser un estado terminal válido");
    }

    @Test
    @DisplayName("Rechaza executionId nulo")
    void rejectsNullExecutionId() {
        assertThatThrownBy(() -> new ExecutionCompletedData(
                null, VALID_IDEMPOTENCY_KEY, VALID_STUDENT_ID, VALID_COURSE_ID, "COMPLETED"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("executionId debe ser un UUID canónico no nulo");
    }

    @ParameterizedTest
    @ValueSource(strings = {"not-a-uuid", "12345", "550E8400-E29B-41D4-A716-446655440000", "1-1-1-1-1"})
    @DisplayName("Rechaza executionId que no cumpla formato canónico UUID minúscula")
    void rejectsNonCanonicalUuid(String invalidUuid) {
        assertThatThrownBy(() -> new ExecutionCompletedData(
                invalidUuid, VALID_IDEMPOTENCY_KEY, VALID_STUDENT_ID, VALID_COURSE_ID, "COMPLETED"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("executionId debe ser un UUID canónico no nulo");
    }

    @Test
    @DisplayName("Rechaza campos de correlación nulos o en blanco")
    void rejectsBlankCorrelationFields() {
        assertThatThrownBy(() -> new ExecutionCompletedData(
                VALID_EXECUTION_ID, null, VALID_STUDENT_ID, VALID_COURSE_ID, "COMPLETED"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("idempotencyKey");

        assertThatThrownBy(() -> new ExecutionCompletedData(
                VALID_EXECUTION_ID, "   ", VALID_STUDENT_ID, VALID_COURSE_ID, "COMPLETED"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("idempotencyKey");

        assertThatThrownBy(() -> new ExecutionCompletedData(
                VALID_EXECUTION_ID, VALID_IDEMPOTENCY_KEY, null, VALID_COURSE_ID, "COMPLETED"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("studentId");

        assertThatThrownBy(() -> new ExecutionCompletedData(
                VALID_EXECUTION_ID, VALID_IDEMPOTENCY_KEY, "  ", VALID_COURSE_ID, "COMPLETED"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("studentId");

        assertThatThrownBy(() -> new ExecutionCompletedData(
                VALID_EXECUTION_ID, VALID_IDEMPOTENCY_KEY, VALID_STUDENT_ID, null, "COMPLETED"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("courseId");

        assertThatThrownBy(() -> new ExecutionCompletedData(
                VALID_EXECUTION_ID, VALID_IDEMPOTENCY_KEY, VALID_STUDENT_ID, " ", "COMPLETED"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("courseId");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "2026-09-21T20:00:00+02:00",
            "2026-09-21T15:00:00-03:00",
            "ayer a la tarde",
            "2026-09-21",
            "invalid-date",
            "2026/09/21 15:00:00"
    })
    @DisplayName("Rechaza finishedAt que no sea estrictamente UTC con sufijo Z")
    void rejectsInvalidFinishedAtFormat(String invalidDate) {
        assertThatThrownBy(() -> new ExecutionCompletedData(
                VALID_EXECUTION_ID, VALID_IDEMPOTENCY_KEY, VALID_STUDENT_ID, VALID_COURSE_ID,
                "COMPLETED", "java21-junit", invalidDate))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("finishedAt debe ser una marca temporal UTC válida terminada en 'Z'");
    }

    @ParameterizedTest
    @ValueSource(strings = {"2026-09-21T18:00:00Z", "2026-09-21T18:00:00z"})
    @DisplayName("Acepta finishedAt UTC conservando el sufijo z minúscula")
    void acceptsValidIsoFinishedAt(String timestamp) {
        ExecutionCompletedData data = new ExecutionCompletedData(
                VALID_EXECUTION_ID, VALID_IDEMPOTENCY_KEY, VALID_STUDENT_ID, VALID_COURSE_ID,
                "COMPLETED", "java21-junit", timestamp);
        assertThat(data.finishedAt()).isEqualTo(timestamp);
    }

    @ParameterizedTest
    @ValueSource(strings = {"2026-09-21T18:00:00Z", "2026-09-21T18:00:00z"})
    void acceptsUtcEventTimeIncludingTheExistingLowercaseSuffix(String timestamp) {
        ExecutionCompletedData data = new ExecutionCompletedData(
                VALID_EXECUTION_ID, VALID_IDEMPOTENCY_KEY, VALID_STUDENT_ID, VALID_COURSE_ID, "COMPLETED");

        ExecutionCompletedEvent event = new ExecutionCompletedEvent(
                "1.0", VALID_EXECUTION_ID, "/services/ms-sandbox", PlatformEventsTopology.EVENT_TYPE_V1,
                timestamp, "application/json", null, null, data);

        assertThat(event.time()).isEqualTo(timestamp);
    }

    @Test
    @DisplayName("Rechaza data nula en ExecutionCompletedEvent")
    void rejectsNullDataInEvent() {
        assertThatThrownBy(() -> ExecutionCompletedEvent.create(null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("data no puede ser nulo");
    }

    @ParameterizedTest
    @ValueSource(strings = {"not-a-uuid", "12345", "550E8400-E29B-41D4-A716-446655440000", ""})
    @DisplayName("Rechaza id de evento que no sea un UUID canónico en minúscula")
    void rejectsInvalidEventId(String invalidId) {
        ExecutionCompletedData data = new ExecutionCompletedData(
                VALID_EXECUTION_ID, VALID_IDEMPOTENCY_KEY, VALID_STUDENT_ID, VALID_COURSE_ID, "COMPLETED");

        assertThatThrownBy(() -> new ExecutionCompletedEvent(
                "1.0", invalidId, "/services/ms-sandbox",
                PlatformEventsTopology.EVENT_TYPE_V1, "2026-09-21T18:00:00Z",
                "application/json", null, null, data))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("id debe ser un UUID canónico no nulo");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "2026-09-21T20:00:00+02:00",
            "2026-09-21T15:00:00-03:00",
            "ayer a la tarde",
            "no-es-fecha",
            "2026-09-21"
    })
    @DisplayName("Rechaza time de evento que no sea estrictamente UTC con sufijo Z")
    void rejectsInvalidEventTime(String invalidTime) {
        ExecutionCompletedData data = new ExecutionCompletedData(
                VALID_EXECUTION_ID, VALID_IDEMPOTENCY_KEY, VALID_STUDENT_ID, VALID_COURSE_ID, "COMPLETED");

        assertThatThrownBy(() -> new ExecutionCompletedEvent(
                "1.0", UUID.randomUUID().toString(), "/services/ms-sandbox",
                PlatformEventsTopology.EVENT_TYPE_V1, invalidTime,
                "application/json", null, null, data))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("time debe ser una marca temporal UTC válida terminada en 'Z'");
    }

    @Test
    @DisplayName("Serializa a JSON omitiendo campos nulos (NON_NULL), sin emitir :null explícito")
    void serializesOmittingNullFields() throws Exception {
        ExecutionCompletedData data = new ExecutionCompletedData(
                VALID_EXECUTION_ID,
                VALID_IDEMPOTENCY_KEY,
                VALID_STUDENT_ID,
                VALID_COURSE_ID,
                "COMPLETED"
        );
        ExecutionCompletedEvent event = ExecutionCompletedEvent.create(data);

        ObjectMapper mapper = new ObjectMapper();
        String json = mapper.writeValueAsString(event);

        // Debe contener los campos requeridos
        assertThat(json).contains("\"executionId\":\"" + VALID_EXECUTION_ID + "\"");
        assertThat(json).contains("\"idempotencyKey\":\"" + VALID_IDEMPOTENCY_KEY + "\"");
        assertThat(json).contains("\"studentId\":\"" + VALID_STUDENT_ID + "\"");
        assertThat(json).contains("\"courseId\":\"" + VALID_COURSE_ID + "\"");
        assertThat(json).contains("\"status\":\"COMPLETED\"");

        // NO debe contener los campos opcionales nulos
        assertThat(json).doesNotContain("\"profileId\"");
        assertThat(json).doesNotContain("\"finishedAt\"");
        assertThat(json).doesNotContain("\"dataschema\"");
        assertThat(json).doesNotContain("\"traceparent\"");
        assertThat(json).doesNotContain(":null");

        // Deserialización simétrica
        ExecutionCompletedEvent deserialized = mapper.readValue(json, ExecutionCompletedEvent.class);
        assertThat(deserialized.id()).isEqualTo(event.id());
        assertThat(deserialized.data().executionId()).isEqualTo(VALID_EXECUTION_ID);
        assertThat(deserialized.data().status()).isEqualTo("COMPLETED");
        assertThat(deserialized.data().profileId()).isNull();
        assertThat(deserialized.data().finishedAt()).isNull();
    }

    private static ExecutionCompletedData sampleData() {
        return new ExecutionCompletedData(
                VALID_EXECUTION_ID, VALID_IDEMPOTENCY_KEY, VALID_STUDENT_ID, VALID_COURSE_ID, "COMPLETED");
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {" ", "\t\n"})
    @DisplayName("Rechaza specversion nulo o en blanco")
    void rejectsMissingSpecversion(final String specversion) {
        final ExecutionCompletedData data = sampleData();
        assertThatThrownBy(() -> new ExecutionCompletedEvent(
                specversion, VALID_EXECUTION_ID, "/services/ms-sandbox",
                PlatformEventsTopology.EVENT_TYPE_V1, "2026-09-21T18:00:00Z",
                "application/json", null, null, data))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("specversion no puede ser nulo ni estar en blanco");
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {" ", "\t\n"})
    @DisplayName("Rechaza source nulo o en blanco")
    void rejectsMissingSource(final String source) {
        final ExecutionCompletedData data = sampleData();
        assertThatThrownBy(() -> new ExecutionCompletedEvent(
                "1.0", VALID_EXECUTION_ID, source,
                PlatformEventsTopology.EVENT_TYPE_V1, "2026-09-21T18:00:00Z",
                "application/json", null, null, data))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("source no puede ser nulo ni estar en blanco");
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {" ", "\t\n"})
    @DisplayName("Rechaza type nulo o en blanco")
    void rejectsMissingType(final String type) {
        final ExecutionCompletedData data = sampleData();
        assertThatThrownBy(() -> new ExecutionCompletedEvent(
                "1.0", VALID_EXECUTION_ID, "/services/ms-sandbox",
                type, "2026-09-21T18:00:00Z",
                "application/json", null, null, data))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("type no puede ser nulo ni estar en blanco");
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {" ", "\t\n"})
    @DisplayName("Rechaza datacontenttype nulo o en blanco")
    void rejectsMissingDatacontenttype(final String datacontenttype) {
        final ExecutionCompletedData data = sampleData();
        assertThatThrownBy(() -> new ExecutionCompletedEvent(
                "1.0", VALID_EXECUTION_ID, "/services/ms-sandbox",
                PlatformEventsTopology.EVENT_TYPE_V1, "2026-09-21T18:00:00Z",
                datacontenttype, null, null, data))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("datacontenttype no puede ser nulo ni estar en blanco");
    }

    @Test
    @DisplayName("Rechaza id de evento nulo")
    void rejectsNullEventId() {
        final ExecutionCompletedData data = sampleData();
        assertThatThrownBy(() -> new ExecutionCompletedEvent(
                "1.0", null, "/services/ms-sandbox",
                PlatformEventsTopology.EVENT_TYPE_V1, "2026-09-21T18:00:00Z",
                "application/json", null, null, data))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("id debe ser un UUID canónico no nulo");
    }

    @Test
    @DisplayName("Rechaza time de evento nulo")
    void rejectsNullEventTime() {
        final ExecutionCompletedData data = sampleData();
        assertThatThrownBy(() -> new ExecutionCompletedEvent(
                "1.0", VALID_EXECUTION_ID, "/services/ms-sandbox",
                PlatformEventsTopology.EVENT_TYPE_V1, null,
                "application/json", null, null, data))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("time debe ser una marca temporal UTC válida terminada en 'Z'");
    }

    @Test
    @DisplayName("Crea correctamente un evento CloudEvents 1.0 con traceparent usando factory de dos argumentos")
    void createsEventWithTraceparentOnly() {
        final String traceparent = "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01";
        final ExecutionCompletedData data = sampleData();

        final ExecutionCompletedEvent event = ExecutionCompletedEvent.create(data, traceparent);

        assertThat(event.traceparent()).isEqualTo(traceparent);
        assertThat(event.dataschema()).isNull();
        assertThat(event.data()).isEqualTo(data);
        assertThat(event.specversion()).isEqualTo("1.0");
    }

    @Test
    @DisplayName("Dos eventos con los mismos campos son iguales y producen idéntico hashCode")
    void equalityAndHashCodeHonorsRecordContract() {
        final ExecutionCompletedData data = sampleData();
        final ExecutionCompletedEvent event1 = new ExecutionCompletedEvent(
                "1.0", VALID_EXECUTION_ID, "/services/ms-sandbox",
                PlatformEventsTopology.EVENT_TYPE_V1, "2026-09-21T18:00:00Z",
                "application/json", "schema-1", "trace-1", data);
        final ExecutionCompletedEvent event2 = new ExecutionCompletedEvent(
                "1.0", VALID_EXECUTION_ID, "/services/ms-sandbox",
                PlatformEventsTopology.EVENT_TYPE_V1, "2026-09-21T18:00:00Z",
                "application/json", "schema-1", "trace-1", data);
        final ExecutionCompletedEvent different = new ExecutionCompletedEvent(
                "1.0", "a1111111-1111-4111-8111-111111111111", "/services/ms-sandbox",
                PlatformEventsTopology.EVENT_TYPE_V1, "2026-09-21T18:00:00Z",
                "application/json", "schema-1", "trace-1", data);

        assertThat(event1).isEqualTo(event2)
                .hasSameHashCodeAs(event2)
                .isNotEqualTo(different);
    }
}
