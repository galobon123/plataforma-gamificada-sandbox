package ar.edu.utn.frc.tup.p4.executions.adapter.persistence;

import ar.edu.utn.frc.tup.p4.executions.domain.EvaluationOutcome;
import ar.edu.utn.frc.tup.p4.executions.domain.ExecutionStatus;
import ar.edu.utn.frc.tup.p4.messaging.events.ExecutionCompletedData;
import ar.edu.utn.frc.tup.p4.messaging.events.ExecutionCompletedEvent;
import ar.edu.utn.frc.tup.p4.shared.ToolVersionReader;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.util.Objects;
import java.util.UUID;

/**
 * Inserts ExecutionCompleted events into outbox_messages when executions close.
 */
@Component
public final class ExecutionCompletedOutboxPublisher {

    /** Logger instance. */
    private static final Logger LOGGER = LoggerFactory.getLogger(ExecutionCompletedOutboxPublisher.class);

    /** Aggregate type for outbox events. */
    private static final String AGGREGATE_TYPE = "Execution";

    /** Message type for ExecutionCompleted events. */
    private static final String OUTBOX_MESSAGE_TYPE = "ExecutionCompleted";

    /** Status for pending outbox messages. */
    private static final String OUTBOX_STATUS_PENDING = "PENDING";

    /** Expected affected row count for single-row updates. */
    private static final int SINGLE_ROW_AFFECTED = 1;

    /** Query to fetch execution correlation data. */
    private static final String SELECT_CORRELATION_SQL =
            "SELECT e.id AS execution_id, e.organization_id, e.traceparent, e.request_id, "
                    + "e.idempotency_key, e.student_id, e.course_id, "
                    + "e.profile_id, e.updated_at, j.attempt_id, j.source_sha, "
                    + "j.score_earned, j.score_max, j.runner_image, j.executor_kind, j.regrade_count AS run_number, "
                    + "j.failure_cause, j.result, CAST(j.tool_snapshot AS text) AS tool_snapshot "
                    + "FROM executions e JOIN grading_job j ON j.execution_id = e.id "
                    + "WHERE j.job_id = ?";

    /** SQL statement to insert outbox message with ON CONFLICT DO NOTHING. */
    static final String INSERT_OUTBOX_SQL =
            "INSERT INTO outbox_messages (id, aggregate_id, organization_id, traceparent, request_id, "
                    + "aggregate_type, type, payload, status, run_number, created_at) "
                    + "VALUES (?, ?, ?, ?, ?, ?, ?, CAST(? AS jsonb), ?, ?, now()) "
                    + "ON CONFLICT (aggregate_id, type, run_number) "
                    + "WHERE type = 'ExecutionCompleted' DO NOTHING";

    /** JDBC template for executing database queries. */
    private final JdbcTemplate jdbcTemplate;

    /** Jackson Object Mapper for CloudEvent JSON serialization. */
    private final ObjectMapper objectMapper;

    /**
     * @param template JDBC template
     * @param mapper Jackson object mapper
     */
    @Autowired
    public ExecutionCompletedOutboxPublisher(final JdbcTemplate template, final ObjectMapper mapper) {
        this.jdbcTemplate = Objects.requireNonNull(template, "template cannot be null");
        this.objectMapper = Objects.requireNonNull(mapper, "mapper cannot be null");
    }

    /**
     * Publishes an ExecutionCompleted event to outbox if the execution was closed.
     *
     * @param jobId internal job id
     * @param status public execution status
     * @param rowsAffectedByClose rows affected by execution close
     */
    public void publishIfClosed(final long jobId, final String status, final int rowsAffectedByClose) {
        if (rowsAffectedByClose != SINGLE_ROW_AFFECTED) {
            return;
        }

        final ExecutionCompletedCorrelation correlation;
        try {
            correlation = jdbcTemplate.queryForObject(
                    SELECT_CORRELATION_SQL,
                    (rs, rowNum) -> new ExecutionCompletedCorrelation(
                            UUID.fromString(rs.getString("execution_id")),
                            UUID.fromString(rs.getString("organization_id")),
                            rs.getString("traceparent"),
                            rs.getString("request_id"),
                            rs.getString("idempotency_key"),
                            rs.getString("student_id"),
                            rs.getString("course_id"),
                            rs.getString("profile_id"),
                            rs.getTimestamp("updated_at"),
                            rs.getString("attempt_id"),
                            rs.getString("source_sha"),
                            rs.getBigDecimal("score_earned"),
                            rs.getBigDecimal("score_max"),
                            rs.getString("runner_image"),
                            rs.getString("executor_kind"),
                            rs.getInt("run_number"),
                            rs.getString("failure_cause"),
                            rs.getString("result"),
                            ToolVersionReader.read(rs.getString("tool_snapshot"))
                    ),
                    jobId
            );
        } catch (final EmptyResultDataAccessException ex) {
            LOGGER.warn("No correlation data found for job {} to write outbox event", jobId);
            return;
        }

        if (correlation == null) {
            return;
        }

        final String finishedAt = correlation.updatedAt() != null
                ? correlation.updatedAt().toInstant().toString()
                : null;

        final ExecutionCompletedData.Score score;
        if (ExecutionStatus.INTERNAL_ERROR.name().equals(status)
                || correlation.scoreEarned() == null || correlation.scoreMax() == null) {
            score = null;
        } else {
            score = new ExecutionCompletedData.Score(correlation.scoreEarned(), correlation.scoreMax());
        }

        final String failureCause = ExecutionStatus.INTERNAL_ERROR.name().equals(status)
                ? resolveFailureCause(correlation.resultJson(), correlation.failureCause())
                : null;

        final String outcome = resolveOutcome(status, score, correlation.resultJson());

        final ExecutionCompletedData data = new ExecutionCompletedData(
                correlation.executionId().toString(),
                correlation.idempotencyKey(),
                correlation.studentId(),
                correlation.courseId(),
                status,
                correlation.profileId(),
                finishedAt,
                correlation.attemptId(),
                correlation.sourceSha(),
                score,
                correlation.runnerImageDigest(),
                correlation.executorKind(),
                failureCause,
                correlation.runNumber(),
                outcome,
                correlation.toolVersion(),
                Objects.requireNonNull(correlation.organizationId(), "organizationId").toString()
        );

        final ExecutionCompletedEvent cloudEvent = ExecutionCompletedEvent.create(data, correlation.traceparent());
        final String payloadJson;
        try {
            payloadJson = objectMapper.writeValueAsString(cloudEvent);
        } catch (final JsonProcessingException ex) {
            throw new IllegalStateException("Error serializing ExecutionCompleted event to JSON", ex);
        }

        final UUID outboxId = UUID.randomUUID();
        final int insertedRows = jdbcTemplate.update(
                INSERT_OUTBOX_SQL,
                outboxId,
                correlation.executionId(),
                correlation.organizationId(),
                correlation.traceparent(),
                correlation.requestId(),
                AGGREGATE_TYPE,
                OUTBOX_MESSAGE_TYPE,
                payloadJson,
                OUTBOX_STATUS_PENDING,
                correlation.runNumber()
        );

        if (insertedRows == SINGLE_ROW_AFFECTED) {
            LOGGER.info("Outbox event registered for execution {} in status {}", correlation.executionId(), status);
        } else {
            LOGGER.warn("Duplicate outbox event omitted for execution {} in status {}",
                    correlation.executionId(), status);
        }
    }

    private String resolveFailureCause(final String resultJson, final String jobFailureCause) {
        if (resultJson != null && !resultJson.isBlank()) {
            try {
                final String agentCause = objectMapper.readTree(resultJson).path("cause").path("code").asText("");
                if (!agentCause.isBlank()) {
                    return agentCause;
                }
            } catch (final JsonProcessingException ex) {
                LOGGER.debug("Could not parse agent failure cause from result JSON; "
                        + "falling back to the job failure cause", ex);
            }
        }
        if (jobFailureCause != null && !jobFailureCause.isBlank()) {
            return jobFailureCause;
        }
        return null;
    }

    private String resolveOutcome(final String status, final ExecutionCompletedData.Score score,
                                  final String resultJson) {
        String explicitOutcome = null;
        if (resultJson != null && !resultJson.isBlank()) {
            try {
                final String reportedOutcome = objectMapper.readTree(resultJson).path("outcome").asText("");
                if (!reportedOutcome.isBlank()) {
                    explicitOutcome = reportedOutcome;
                }
            } catch (final JsonProcessingException ex) {
                LOGGER.debug("Could not parse explicit outcome from result JSON", ex);
            }
        }
        return EvaluationOutcome.of(ExecutionStatus.valueOf(status), score != null, explicitOutcome)
                .map(Enum::name)
                .orElse(null);
    }

    /**
     * Record for execution correlation data.
     *
     * @param executionId execution UUID
     * @param organizationId owning organization UUID
     * @param traceparent request W3C trace context
     * @param requestId request correlation id
     * @param idempotencyKey idempotency key
     * @param studentId student ID
     * @param courseId course ID
     * @param profileId profile ID
     * @param updatedAt updated timestamp
     * @param attemptId attempt ID
     * @param sourceSha source SHA
     * @param scoreEarned score earned
     * @param scoreMax score max
     * @param runnerImageDigest runner image pinned digest
     * @param executorKind executor kind
     * @param runNumber run of the execution that closed: 0 the original, N the N-th teacher re-run (#555)
     * @param failureCause technical failure cause recorded on job
     * @param resultJson agent result JSON recorded on job
     * @param toolVersion tool version frozen at accept, null for a job accepted before V44 (HU-12.3-T2)
     */
    record ExecutionCompletedCorrelation(
            UUID executionId,
            UUID organizationId,
            String traceparent,
            String requestId,
            String idempotencyKey,
            String studentId,
            String courseId,
            String profileId,
            Timestamp updatedAt,
            String attemptId,
            String sourceSha,
            BigDecimal scoreEarned,
            BigDecimal scoreMax,
            String runnerImageDigest,
            String executorKind,
            int runNumber,
            String failureCause,
            String resultJson,
            String toolVersion) {

    }
}
