package ar.edu.utn.frc.tup.p4.authz;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class OrganizationStatusListenerTest {
    private static final UUID ORGANIZATION_ID = UUID.fromString("11111111-1111-4111-8111-111111111111");
    private final OrganizationStatusRepository repository = mock(OrganizationStatusRepository.class);
    private final OrganizationStatusListener listener = new OrganizationStatusListener(new ObjectMapper(), repository);

    @Test
    void appliesVerifiedSuspensionEvent() {
        listener.onMessage(event("ORGANIZATION_SUSPENDED", 1, "tema-01-users-service", "SUSPENDED"));

        verify(repository).upsert(ORGANIZATION_ID, "SUSPENDED");
    }

    @Test
    void ignoresUnknownEvents() {
        listener.onMessage(event("STUDENT_ENROLLED", 1, "tema-01-users-service", "ACTIVE"));

        verifyNoInteractions(repository);
    }

    @Test
    void ignoresEventsFromUnexpectedProducerOrVersion() {
        listener.onMessage(event("ORGANIZATION_CREATED", 2, "tema-01-users-service", "ACTIVE"));
        listener.onMessage(event("ORGANIZATION_CREATED", 1, "other-service", "ACTIVE"));

        verifyNoInteractions(repository);
    }

    @Test
    void ignoresPayloadStatusThatDoesNotMatchTheEventType() {
        listener.onMessage(event("ORGANIZATION_SUSPENDED", 1, "tema-01-users-service", "ACTIVE"));

        verifyNoInteractions(repository);
    }

    @Test
    void ignoresAMalformedPayload() {
        listener.onMessage("not json");

        verifyNoInteractions(repository);
    }

    @Test
    void propagatesAnOrganizationlessEventSoKafkaCanRetryAndDeadLetterIt() {
        String eventWithoutOrganization = event("ORGANIZATION_CREATED", 1, "tema-01-users-service", "ACTIVE")
                .replace("\"organization_id\":\"" + ORGANIZATION_ID + "\",", "");

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> listener.onMessage(eventWithoutOrganization))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("organization_id");
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> listener.onMessage(
                event("ORGANIZATION_CREATED", 1, "tema-01-users-service", "ACTIVE")
                        .replace(ORGANIZATION_ID.toString(), "not-a-uuid")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("organization_id");

        verifyNoInteractions(repository);
    }

    @Test
    void rejectsAnEventWhoseEnvelopeAndPayloadOrganizationsConflict() {
        String conflictingOrganizations = event("ORGANIZATION_CREATED", 1, "tema-01-users-service", "ACTIVE")
                .replace("\"organization_id\":\"" + ORGANIZATION_ID + "\",\"payload\"",
                        "\"organization_id\":\"22222222-2222-4222-8222-222222222222\",\"payload\"");

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> listener.onMessage(conflictingOrganizations))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("conflicting organization_id");
        verifyNoInteractions(repository);
    }

    @Test
    void propagatesADatabaseFailureSoTheMessageIsRetried() {
        org.mockito.Mockito.doThrow(new org.springframework.dao.DataAccessResourceFailureException("db down"))
                .when(repository).upsert(ORGANIZATION_ID, "ACTIVE");

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> listener.onMessage(
                event("ORGANIZATION_CREATED", 1, "tema-01-users-service", "ACTIVE")))
                .isInstanceOf(org.springframework.dao.DataAccessException.class);
    }

    private String event(final String type, final int version, final String producer, final String status) {
        return "{\"event_id\":\"44444444-4444-4444-8444-444444444444\","
                + "\"event_type\":\"" + type + "\",\"event_version\":" + version + ","
                + "\"timestamp\":\"2026-10-21T00:00:00Z\",\"producer\":\"" + producer + "\","
                + "\"organization_id\":\"" + ORGANIZATION_ID + "\","
                + "\"payload\":{\"organization_id\":\"" + ORGANIZATION_ID + "\","
                + "\"status\":\"" + status + "\"}}";
    }
}
