package ar.edu.utn.frc.tup.p4.executions.adapter.controller;

import ar.edu.utn.frc.tup.p4.executions.domain.GradingJobView;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.json.JsonMapper;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** Issue 388: terminal metadata, duration boundaries and additive wire compatibility. */
class ExecutionResponseMetadataTest {

    private static final UUID ID = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final Instant CREATED = Instant.parse("2026-10-19T10:00:00Z");
    private static final Instant CLAIMED = CREATED.plusSeconds(10);
    private static final Instant COMPLETED = CLAIMED.plusMillis(2345);
    private final JsonMapper mapper = JsonMapper.builder().build();

    @ParameterizedTest
    @ValueSource(strings = {"COMPLETED", "INFRA_FAILED", "TIMED_OUT"})
    void terminalStatesExposePersistedValues(final String state) {
        final ExecutionResponse response = response(state, CLAIMED, COMPLETED);
        assertThat(response.createdAt()).isEqualTo(CREATED);
        assertThat(response.completedAt()).isEqualTo(COMPLETED);
        assertThat(response.durationMs()).isEqualTo(2345L);
        assertThat(response.attemptId()).isEqualTo("attempt-42");
        assertThat(response.sourceSha()).isEqualTo("a".repeat(40));
        assertThat(response.profileId()).isEqualTo("java21-junit");
    }

    @ParameterizedTest
    @ValueSource(strings = {"PENDING", "DISPATCHED", "RUNNING"})
    void inFlightOmitsEvenPopulatedMetadata(final String state) {
        final var json = mapper.valueToTree(response(state, CLAIMED, COMPLETED));
        for (final String field : List.of("created_at", "completed_at", "duration_ms",
                "attempt_id", "source_sha", "profile_id")) {
            assertThat(json.has(field)).as(field).isFalse();
        }
    }

    @Test
    void missingClaimOrCompletionOmitsDuration() {
        assertThat(response("COMPLETED", null, COMPLETED).durationMs()).isNull();
        assertThat(response("COMPLETED", CLAIMED, null).durationMs()).isNull();
        assertThat(response("COMPLETED", null, null).durationMs()).isNull();
        assertThat(mapper.valueToTree(response("COMPLETED", null, null)).has("completed_at")).isFalse();
    }

    @Test
    void zeroDurationAndSubMillisecondPrecisionArePreserved() {
        assertThat(response("COMPLETED", CLAIMED, CLAIMED).durationMs()).isZero();
        assertThat(response("COMPLETED", CLAIMED, CLAIMED.plusNanos(999999)).durationMs()).isZero();
        assertThat(response("COMPLETED", CLAIMED, CLAIMED.plusNanos(1999999)).durationMs()).isEqualTo(1L);
    }

    @ParameterizedTest
    @ValueSource(strings = {"COMPLETED", "TIMEOUT", "OOM", "INFRA_ERROR", "UNKNOWN"})
    void metadataDoesNotDependOnAgentSuccess(final String status) {
        final GradingJobView job = new GradingJobView(ID, "COMPLETED", "{\"status\":\"" + status + "\"}",
                null, null, null, List.of(), CREATED, CLAIMED, COMPLETED, "attempt-42", "sha", "profile", null, null, null);
        assertThat(ExecutionResponse.from(job).durationMs()).isEqualTo(2345L);
    }

    @Test
    void oldConstructorsOmitUnknownMetadata() {
        final List<GradingJobView> views = List.of(
                new GradingJobView(ID, "COMPLETED", null, null, null),
                new GradingJobView(ID, "COMPLETED", null, null, null, null),
                new GradingJobView(ID, "COMPLETED", null, null, null, null, List.of()));
        for (final GradingJobView view : views) {
            final var json = mapper.valueToTree(ExecutionResponse.from(view));
            for (final String field : List.of("created_at", "completed_at", "duration_ms",
                    "attempt_id", "source_sha", "profile_id")) {
                assertThat(json.has(field)).as(field).isFalse();
            }
        }
        assertThat(mapper.valueToTree(new ExecutionResponse(ID.toString(), "COMPLETED", null)).size())
                .isEqualTo(2);
    }

    @Test
    void tolerantExistingClientReadsAdditiveResponse() {
        final String json = mapper.writeValueAsString(response("COMPLETED", CLAIMED, COMPLETED));
        final LegacyClient client = mapper.readValue(json, LegacyClient.class);
        assertThat(client.executionId()).isEqualTo(ID.toString());
        assertThat(client.status()).isEqualTo("COMPLETED");
        final var tree = mapper.readTree(json);
        assertThat(tree.get("created_at").asString()).isEqualTo(CREATED.toString());
        assertThat(tree.get("duration_ms").asLong()).isEqualTo(2345L);
        assertThat(tree.has("claimed_at")).isFalse();
        assertThat(tree.has("dispatched_at")).isFalse();
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record LegacyClient(@JsonProperty("execution_id") String executionId, String status) { }

    private static ExecutionResponse response(final String state, final Instant claimed, final Instant completed) {
        return ExecutionResponse.from(new GradingJobView(ID, state, "{\"status\":\"COMPLETED\"}",
                null, null, null, List.of(), CREATED, claimed, completed,
                "attempt-42", "a".repeat(40), "java21-junit", null, null, null));
    }
}
