package ar.edu.utn.frc.tup.p4.messaging.events;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

class ExecutionCompletedOrganizationTest {
    private static final String EXECUTION_ID = "33333333-3333-4333-8333-333333333333";
    private static final String ORGANIZATION_ID = "11111111-1111-4111-8111-111111111111";

    @Test
    void serializesOrganizationOnDataAndPlatformEnvelope() throws Exception {
        ExecutionCompletedData data = new ExecutionCompletedData(EXECUTION_ID, "key-1", "student-1", "course-1",
                "COMPLETED", "java21", null, null, null, null, null, null, null, null, null, null, ORGANIZATION_ID);
        PlatformEventEnvelope<ExecutionCompletedPayload> envelope = new PlatformEventEnvelope<>(
                "44444444-4444-4444-8444-444444444444", "PLATFORM_EVENT", 1,
                "2026-10-21T00:00:00Z", "sandbox-service", ExecutionCompletedPayload.from(data), ORGANIZATION_ID);
        JsonNode json = new ObjectMapper().readTree(new ObjectMapper().writeValueAsBytes(envelope));

        assertThat(json.path("organization_id").asText()).isEqualTo(ORGANIZATION_ID);
        assertThat(json.path("payload").path("organization_id").asText()).isEqualTo(ORGANIZATION_ID);
        String storedData = new ObjectMapper().writeValueAsString(data);
        assertThat(storedData).contains("\"organizationId\"").doesNotContain("\"organization_id\"");
    }

    @Test
    void rejectsNonCanonicalOrganizationIdentifiers() {
        assertThatThrownBy(() -> new ExecutionCompletedData(EXECUTION_ID, "key-1", "student-1", "course-1",
                "COMPLETED", "java21", null, null, null, null, null, null, null, null, null, null, "not-a-uuid"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsNonCanonicalOrganizationOnThePlatformEnvelope() {
        assertThatThrownBy(() -> new PlatformEventEnvelope<>("44444444-4444-4444-8444-444444444444",
                "PLATFORM_EVENT", 1, "2026-10-21T00:00:00Z", "sandbox-service", "payload", "not-a-uuid"))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
