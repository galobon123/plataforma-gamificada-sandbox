package ar.edu.utn.frc.tup.p4.messaging.events;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.HashSet;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Payload del mensaje Kafka de {@code EXECUTION_COMPLETED} (issue 273): claves en snake_case, campos
 * opcionales omitidos cuando son nulos y mapeo desde {@link ExecutionCompletedData}.
 */
class ExecutionCompletedPayloadTest {

    private static final String EXECUTION_ID = "550e8400-e29b-41d4-a716-446655440000";
    private static final String SHA = "3f9a1c2e4b5d6f708192a3b4c5d6e7f809102132";

    /** Mapper sin estrategia de nombres global, como el de la aplicación. */
    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void serializesOnlyTheFiveRequiredKeysWithoutNullsOrEmptyObjects() throws Exception {
        ExecutionCompletedData data = new ExecutionCompletedData(
                EXECUTION_ID, "idem-1", "student-42", "course-101", "COMPLETED");

        String json = mapper.writeValueAsString(ExecutionCompletedPayload.from(data));

        assertThat(json).isEqualTo("{\"execution_id\":\"" + EXECUTION_ID + "\","
                + "\"idempotency_key\":\"idem-1\",\"student_id\":\"student-42\","
                + "\"course_id\":\"course-101\",\"status\":\"COMPLETED\"}");
    }

    @Test
    void serializesAttemptIdAndShaWithoutScoreAndWithoutRunMetadata() throws Exception {
        ExecutionCompletedData data = new ExecutionCompletedData(
                EXECUTION_ID, "idem-1", "student-42", "course-101", "INTERNAL_ERROR", null,
                null, "attempt-7", SHA, null);

        String json = mapper.writeValueAsString(ExecutionCompletedPayload.from(data));

        assertThat(json).isEqualTo("{\"execution_id\":\"" + EXECUTION_ID + "\","
                + "\"idempotency_key\":\"idem-1\",\"student_id\":\"student-42\","
                + "\"course_id\":\"course-101\",\"status\":\"INTERNAL_ERROR\","
                + "\"attempt_id\":\"attempt-7\",\"sha\":\"" + SHA + "\"}");
    }

    @Test
    void serializesTheProfileIdAloneWithoutFinishedAt() {
        ExecutionCompletedData data = new ExecutionCompletedData(
                EXECUTION_ID, "idem-1", "student-42", "course-101", "COMPLETED", "java21-junit", null);

        JsonNode json = mapper.valueToTree(ExecutionCompletedPayload.from(data));

        assertThat(fieldNames(json)).containsExactlyInAnyOrder(
                "execution_id", "idempotency_key", "student_id", "course_id", "status", "profile_id");
        assertThat(json.get("profile_id").asText()).isEqualTo("java21-junit");
    }

    @Test
    void serializesFinishedAtAloneWithoutTheProfileId() {
        ExecutionCompletedData data = new ExecutionCompletedData(
                EXECUTION_ID, "idem-1", "student-42", "course-101", "COMPLETED", null, "2026-10-06T18:00:00Z");

        JsonNode json = mapper.valueToTree(ExecutionCompletedPayload.from(data));

        assertThat(fieldNames(json)).containsExactlyInAnyOrder(
                "execution_id", "idempotency_key", "student_id", "course_id", "status", "finished_at");
        assertThat(json.get("finished_at").asText()).isEqualTo("2026-10-06T18:00:00Z");
    }

    @Test
    void serializesTheRequiredFieldsWithSnakeCaseKeysAndOmitsTheOptionalOnes() {
        ExecutionCompletedData data = new ExecutionCompletedData(
                EXECUTION_ID, "idem-1", "student-42", "course-101", "COMPLETED");

        JsonNode json = mapper.valueToTree(ExecutionCompletedPayload.from(data));

        assertThat(fieldNames(json)).containsExactlyInAnyOrder(
                "execution_id", "idempotency_key", "student_id", "course_id", "status");
        assertThat(json.get("execution_id").asText()).isEqualTo(EXECUTION_ID);
        assertThat(json.get("idempotency_key").asText()).isEqualTo("idem-1");
        assertThat(json.get("student_id").asText()).isEqualTo("student-42");
        assertThat(json.get("course_id").asText()).isEqualTo("course-101");
        assertThat(json.get("status").asText()).isEqualTo("COMPLETED");
    }

    @Test
    void serializesEveryFieldWithSnakeCaseKeysIncludingTheScoreAndNeverCamelCase() throws Exception {
        ExecutionCompletedData data = new ExecutionCompletedData(
                EXECUTION_ID, "idem-1", "student-42", "course-101", "COMPLETED", "java21-junit",
                "2026-10-06T18:00:00Z", "attempt-7", SHA,
                new ExecutionCompletedData.Score(new BigDecimal("8.50"), new BigDecimal("10")));

        String json = mapper.writeValueAsString(ExecutionCompletedPayload.from(data));

        assertThat(json).isEqualTo("{\"execution_id\":\"" + EXECUTION_ID + "\",\"idempotency_key\":\"idem-1\","
                + "\"student_id\":\"student-42\",\"course_id\":\"course-101\",\"status\":\"COMPLETED\","
                + "\"profile_id\":\"java21-junit\",\"finished_at\":\"2026-10-06T18:00:00Z\","
                + "\"attempt_id\":\"attempt-7\",\"sha\":\"" + SHA + "\","
                + "\"score\":{\"earned\":8.50,\"max\":10}}");
        assertThat(json).doesNotContain("executionId", "idempotencyKey", "studentId", "courseId",
                "profileId", "finishedAt", "attemptId");
    }

    @Test
    void omitsTheScoreWhenThereIsNoGradeButKeepsAttemptIdAndSha() {
        ExecutionCompletedData data = new ExecutionCompletedData(
                EXECUTION_ID, "idem-1", "student-42", "course-101", "INTERNAL_ERROR", "java21-junit",
                "2026-10-06T18:00:00Z", "attempt-7", SHA, null);

        JsonNode json = mapper.valueToTree(ExecutionCompletedPayload.from(data));

        assertThat(fieldNames(json)).contains("attempt_id", "sha").doesNotContain("score");
    }

    @Test
    void mapsEveryFieldOfTheDataRecord() {
        ExecutionCompletedData data = new ExecutionCompletedData(
                EXECUTION_ID, "idem-1", "student-42", "course-101", "COMPLETED", "java21-junit",
                "2026-10-06T18:00:00Z", "attempt-7", SHA,
                new ExecutionCompletedData.Score(new BigDecimal("8.5"), new BigDecimal("10")));

        ExecutionCompletedPayload payload = ExecutionCompletedPayload.from(data);

        assertThat(payload.correlation().executionId()).isEqualTo(EXECUTION_ID);
        assertThat(payload.correlation().idempotencyKey()).isEqualTo("idem-1");
        assertThat(payload.correlation().studentId()).isEqualTo("student-42");
        assertThat(payload.correlation().courseId()).isEqualTo("course-101");
        assertThat(payload.status()).isEqualTo("COMPLETED");
        assertThat(payload.run().profileId()).isEqualTo("java21-junit");
        assertThat(payload.run().finishedAt()).isEqualTo("2026-10-06T18:00:00Z");
        assertThat(payload.grading().attemptId()).isEqualTo("attempt-7");
        assertThat(payload.grading().sha()).isEqualTo(SHA);
        assertThat(payload.grading().score().earned()).isEqualByComparingTo("8.5");
        assertThat(payload.grading().score().max()).isEqualByComparingTo("10");
    }

    @Test
    void serializesFailureCauseWhenStatusIsInternalError() throws Exception {
        ExecutionCompletedData data = new ExecutionCompletedData(
                EXECUTION_ID, "idem-1", "student-42", "course-101", "INTERNAL_ERROR",
                "java21-junit", "2026-10-06T18:00:00Z", "attempt-7", SHA, null,
                null, null, "invalid_grading_config");

        String json = mapper.writeValueAsString(ExecutionCompletedPayload.from(data));

        assertThat(json).contains("\"failure_cause\":\"invalid_grading_config\"");
    }

    @Test
    void rejectsANullData() {
        assertThatThrownBy(() -> ExecutionCompletedPayload.from(null))
                .isInstanceOf(NullPointerException.class);
    }

    private static Set<String> fieldNames(final JsonNode node) {
        Set<String> names = new HashSet<>();
        node.fieldNames().forEachRemaining(names::add);
        return names;
    }

    @Test
    void serializesRunnerImageDigestAloneWithoutOtherRunMetadata() {
        final String digest = "ghcr.io/runner@sha256:ebc3624fd58a40d7fb4a5d7b3f41eedd8cf4017e11ea2a5ec959efda2f93442d";
        final ExecutionCompletedData data = new ExecutionCompletedData(
                EXECUTION_ID, "idem-1", "student-42", "course-101", "COMPLETED",
                null, null, null, null, null,
                digest, null, null, null, null);

        final ExecutionCompletedPayload payload = ExecutionCompletedPayload.from(data);
        final JsonNode json = mapper.valueToTree(payload);

        assertThat(payload.run()).isNotNull();
        assertThat(payload.run().runnerImageDigest()).isEqualTo(digest);
        assertThat(payload.run().profileId()).isNull();
        assertThat(payload.run().finishedAt()).isNull();
        assertThat(payload.run().executorKind()).isNull();
        assertThat(json.has("runner_image_digest")).isTrue();
        assertThat(json.get("runner_image_digest").asText()).isEqualTo(digest);
        assertThat(json.has("profile_id")).isFalse();
        assertThat(json.has("finished_at")).isFalse();
        assertThat(json.has("executor_kind")).isFalse();
    }

    @Test
    void serializesExecutorKindAloneWithoutOtherRunMetadata() {
        final ExecutionCompletedData data = new ExecutionCompletedData(
                EXECUTION_ID, "idem-1", "student-42", "course-101", "COMPLETED",
                null, null, null, null, null,
                null, "LOCAL_DOCKER", null, null, null);

        final ExecutionCompletedPayload payload = ExecutionCompletedPayload.from(data);
        final JsonNode json = mapper.valueToTree(payload);

        assertThat(payload.run()).isNotNull();
        assertThat(payload.run().executorKind()).isEqualTo("LOCAL_DOCKER");
        assertThat(payload.run().profileId()).isNull();
        assertThat(payload.run().finishedAt()).isNull();
        assertThat(payload.run().runnerImageDigest()).isNull();
        assertThat(json.has("executor_kind")).isTrue();
        assertThat(json.get("executor_kind").asText()).isEqualTo("LOCAL_DOCKER");
        assertThat(json.has("profile_id")).isFalse();
        assertThat(json.has("finished_at")).isFalse();
        assertThat(json.has("runner_image_digest")).isFalse();
    }

    @Test
    void runConvenienceConstructorLeavesDigestAndKindNull() {
        final ExecutionCompletedPayload.Run run = new ExecutionCompletedPayload.Run(
                "java21-junit", "2026-10-06T18:00:00Z");

        assertThat(run.profileId()).isEqualTo("java21-junit");
        assertThat(run.finishedAt()).isEqualTo("2026-10-06T18:00:00Z");
        assertThat(run.runnerImageDigest()).isNull();
        assertThat(run.executorKind()).isNull();
    }

    @Test
    void fullPayloadRoundTripsWithAllNestedFields() throws Exception {
        final ExecutionCompletedData data = new ExecutionCompletedData(
                EXECUTION_ID, "idem-1", "student-42", "course-101", "COMPLETED",
                "java21-junit", "2026-10-06T18:00:00Z", "attempt-7", SHA,
                new ExecutionCompletedData.Score(new BigDecimal("8.50"), new BigDecimal("10")),
                "ghcr.io/runner@sha256:ebc3624fd58a40d7fb4a5d7b3f41eedd8cf4017e11ea2a5ec959efda2f93442d",
                "GITHUB_ACTIONS", null, 2, "GRADED");

        final ExecutionCompletedPayload original = ExecutionCompletedPayload.from(data);
        final String json = mapper.writeValueAsString(original);
        final ExecutionCompletedPayload read = mapper.readValue(json, ExecutionCompletedPayload.class);

        assertThat(read).isEqualTo(original)
                .hasSameHashCodeAs(original);
    }

    @Test
    void minimalPayloadRoundTripsOmittingOptionalFields() throws Exception {
        final ExecutionCompletedData data = new ExecutionCompletedData(
                EXECUTION_ID, "idem-1", "student-42", "course-101", "COMPLETED");

        final ExecutionCompletedPayload original = ExecutionCompletedPayload.from(data);
        final String json = mapper.writeValueAsString(original);
        final ExecutionCompletedPayload read = mapper.readValue(json, ExecutionCompletedPayload.class);

        assertThat(read.correlation()).isEqualTo(original.correlation());
        assertThat(read.status()).isEqualTo(original.status());
        // Jackson unwrapped deserializer instantiates inner records with all-null components
        assertThat(read.run()).isEqualTo(new ExecutionCompletedPayload.Run(null, null, null, null));
        assertThat(read.grading()).isEqualTo(new ExecutionCompletedPayload.Grading(null, null, null));
        assertThat(read.runNumber()).isNull();
        assertThat(read.outcome()).isNull();
        assertThat(read.failureCause()).isNull();
        // Wire idempotence: re-serializing the deserialized payload produces identical JSON
        assertThat(mapper.writeValueAsString(read)).isEqualTo(json);
    }

    @Test
    void equalityAndHashCodeHonorsRecordContract() {
        final ExecutionCompletedData data = new ExecutionCompletedData(
                EXECUTION_ID, "idem-1", "student-42", "course-101", "COMPLETED");
        final ExecutionCompletedPayload payload1 = ExecutionCompletedPayload.from(data);
        final ExecutionCompletedPayload payload2 = ExecutionCompletedPayload.from(data);
        final ExecutionCompletedPayload different = ExecutionCompletedPayload.from(new ExecutionCompletedData(
                "550e8400-e29b-41d4-a716-446655440001", "idem-1", "student-42", "course-101", "COMPLETED"));

        assertThat(payload1).isEqualTo(payload2)
                .hasSameHashCodeAs(payload2)
                .isNotEqualTo(different);
    }
}
