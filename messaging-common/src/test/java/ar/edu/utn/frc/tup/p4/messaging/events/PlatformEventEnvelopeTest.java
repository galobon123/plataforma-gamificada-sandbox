package ar.edu.utn.frc.tup.p4.messaging.events;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Validates the public platform envelope independently of its business payload. */
class PlatformEventEnvelopeTest {

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {" ", "\t\n"})
    void rejectsMissingEventIds(String eventId) {
        assertThatThrownBy(() -> new PlatformEventEnvelope<>(
                eventId, "ExecutionCompleted", 1, "2026-10-18T18:00:00Z", "sandbox", "payload"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("eventId");
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {" ", "\t\n"})
    void rejectsMissingEventTypes(String eventType) {
        assertThatThrownBy(() -> new PlatformEventEnvelope<>(
                "event-1", eventType, 1, "2026-10-18T18:00:00Z", "sandbox", "payload"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("eventType");
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {" ", "\t\n"})
    void rejectsMissingProducers(String producer) {
        assertThatThrownBy(() -> new PlatformEventEnvelope<>(
                "event-1", "ExecutionCompleted", 1, "2026-10-18T18:00:00Z", producer, "payload"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("producer");
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {
            " ", "arbitrary text", "2026-10-18", "2026-13-18T18:00:00Z",
            "2026-10-18T18:00:00+00:00", "2026-10-18T20:00:00+02:00",
            "2026-10-18T15:00:00-03:00", "2026-10-18T18:00:00"
    })
    void rejectsInvalidTimestamps(String timestamp) {
        assertThatThrownBy(() -> new PlatformEventEnvelope<>(
                "event-1", "ExecutionCompleted", 1, timestamp, "sandbox", "payload"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("timestamp");
    }

    @Test
    void rejectsANullPayload() {
        assertThatThrownBy(() -> new PlatformEventEnvelope<>(
                "event-1", "ExecutionCompleted", 1, "2026-10-18T18:00:00Z", "sandbox", null))
                .isInstanceOf(NullPointerException.class)
                .hasMessageContaining("payload");
    }

    @ParameterizedTest
    @ValueSource(strings = {"2026-10-18T18:00:00Z", "2026-10-18T18:00:00z"})
    void serializesTheSixPlatformFieldsWithSnakeCaseNames(String timestamp) throws Exception {
        PlatformEventEnvelope<String> envelope = new PlatformEventEnvelope<>(
                "event-1", "ExecutionCompleted", 1, timestamp, "sandbox", "payload");

        ObjectMapper mapper = new ObjectMapper();

        assertThat(mapper.readTree(mapper.writeValueAsString(envelope))).isEqualTo(mapper.readTree("""
                {"event_id":"event-1","event_type":"ExecutionCompleted","event_version":1,
                 "timestamp":"%s","producer":"sandbox","payload":"payload"}
                """.formatted(timestamp)));
    }

    @Test
    void roundTripsThroughJacksonDeserialization() throws Exception {
        final PlatformEventEnvelope<String> envelope = new PlatformEventEnvelope<>(
                "event-1", "ExecutionCompleted", 1, "2026-10-18T18:00:00Z", "sandbox", "payload");
        final ObjectMapper mapper = new ObjectMapper();
        final String json = mapper.writeValueAsString(envelope);

        final PlatformEventEnvelope<String> read = mapper.readValue(
                json, new com.fasterxml.jackson.core.type.TypeReference<PlatformEventEnvelope<String>>() {});

        assertThat(read).isEqualTo(envelope)
                .hasSameHashCodeAs(envelope);
    }

    @Test
    void equalityAndHashCodeHonorsRecordContract() {
        final PlatformEventEnvelope<String> env1 = new PlatformEventEnvelope<>(
                "event-1", "ExecutionCompleted", 1, "2026-10-18T18:00:00Z", "sandbox", "payload");
        final PlatformEventEnvelope<String> env2 = new PlatformEventEnvelope<>(
                "event-1", "ExecutionCompleted", 1, "2026-10-18T18:00:00Z", "sandbox", "payload");
        final PlatformEventEnvelope<String> different = new PlatformEventEnvelope<>(
                "event-2", "ExecutionCompleted", 1, "2026-10-18T18:00:00Z", "sandbox", "payload");

        assertThat(env1).isEqualTo(env2)
                .hasSameHashCodeAs(env2)
                .isNotEqualTo(different);
    }
}
