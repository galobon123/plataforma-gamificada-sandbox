package ar.edu.utn.frc.tup.p4.executions.adapter.persistence;

import ar.edu.utn.frc.tup.p4.TestOrganizationIds;

import ar.edu.utn.frc.tup.p4.authz.OrganizationContext;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Unit tests for {@link ExecutionCompletedOutboxPublisher}.
 */
@ExtendWith(MockitoExtension.class)
class ExecutionCompletedOutboxPublisherTest {

    private static final long JOB_ID = 42L;
    private static final UUID EXEC_ID = UUID.fromString("550e8400-e29b-41d4-a716-446655440000");
    private static final String SHA = "3f9a1c2e4b5d6f708192a3b4c5d6e7f809102132";

    @Mock
    private JdbcTemplate jdbcTemplate;

    @Captor
    private ArgumentCaptor<RowMapper<ExecutionCompletedOutboxPublisher.ExecutionCompletedCorrelation>> rowMapperCaptor;

    private ExecutionCompletedOutboxPublisher publisher;

    @BeforeEach
    void setUp() {
        publisher = new ExecutionCompletedOutboxPublisher(jdbcTemplate, new ObjectMapper());
    }

    @Test
    void publishIfClosedDoesNothingWhenRowsAffectedIsNotOne() {
        publisher.publishIfClosed(JOB_ID, "COMPLETED", 0);

        verify(jdbcTemplate, never()).queryForObject(anyString(), any(RowMapper.class), any());
    }

    @Test
    void publishIfClosedInsertsOutboxMessageForValidJob() {
        final ExecutionCompletedOutboxPublisher.ExecutionCompletedCorrelation correlation =
                new ExecutionCompletedOutboxPublisher.ExecutionCompletedCorrelation(
                EXEC_ID,
                TestOrganizationIds.ORGANIZATION_ID,
                null,
                null,
                "idemp-key",
                "student-1",
                "course-1",
                "java21-junit",
                Timestamp.from(Instant.parse("2026-10-06T18:00:00Z")),
                "attempt-1",
                SHA,
                new BigDecimal("80.00"),
                new BigDecimal("100.00"),
                null,
                null,
                0,
                null,
                null,
                null
        );

        when(jdbcTemplate.queryForObject(anyString(), rowMapperCaptor.capture(), eq(JOB_ID)))
                .thenReturn(correlation);

        final ArgumentCaptor<String> payloadCaptor = ArgumentCaptor.forClass(String.class);

        publisher.publishIfClosed(JOB_ID, "COMPLETED", 1);

        verify(jdbcTemplate).update(
                eq(ExecutionCompletedOutboxPublisher.INSERT_OUTBOX_SQL),
                any(UUID.class),
                eq(EXEC_ID),
                eq(TestOrganizationIds.ORGANIZATION_ID),
                isNull(),
                isNull(),
                eq("Execution"),
                eq("ExecutionCompleted"),
                payloadCaptor.capture(),
                eq("PENDING"),
                eq(0)
        );

        final String payload = payloadCaptor.getValue();
        assertThat(payload).contains("organizationId");
        assertThat(payload).doesNotContain("runnerImageDigest");
        assertThat(payload).doesNotContain("executorKind");
    }

    @Test
    void publishIfClosedIncludesRunnerImageAndExecutorKindWhenPresent() {
        final String digest = "ghcr.io/test/runner@sha256:" + "a".repeat(64);
        final ExecutionCompletedOutboxPublisher.ExecutionCompletedCorrelation correlation =
                new ExecutionCompletedOutboxPublisher.ExecutionCompletedCorrelation(
                EXEC_ID,
                TestOrganizationIds.ORGANIZATION_ID,
                null,
                null,
                "idemp-key",
                "student-1",
                "course-1",
                "java21-junit",
                Timestamp.from(Instant.parse("2026-10-06T18:00:00Z")),
                "attempt-1",
                SHA,
                new BigDecimal("80.00"),
                new BigDecimal("100.00"),
                digest,
                "GITHUB_ACTIONS",
                0,
                null,
                null,
                "1.2.2"
        );

        when(jdbcTemplate.queryForObject(anyString(), rowMapperCaptor.capture(), eq(JOB_ID)))
                .thenReturn(correlation);

        final ArgumentCaptor<String> payloadCaptor = ArgumentCaptor.forClass(String.class);

        publisher.publishIfClosed(JOB_ID, "COMPLETED", 1);

        verify(jdbcTemplate).update(
                eq(ExecutionCompletedOutboxPublisher.INSERT_OUTBOX_SQL),
                any(UUID.class),
                eq(EXEC_ID),
                eq(TestOrganizationIds.ORGANIZATION_ID),
                isNull(),
                isNull(),
                eq("Execution"),
                eq("ExecutionCompleted"),
                payloadCaptor.capture(),
                eq("PENDING"),
                eq(0)
        );

        final String payload = payloadCaptor.getValue();
        assertThat(payload).contains(digest);
        assertThat(payload).contains("runnerImageDigest");
        assertThat(payload).contains("GITHUB_ACTIONS");
        assertThat(payload).contains("executorKind");
        assertThat(payload).contains("\"toolVersion\":\"1.2.2\"");
    }

    @Test
    void rowMapperMapsAllFieldsIncludingRunnerImageAndExecutorKind() throws SQLException {
        publisher.publishIfClosed(JOB_ID, "COMPLETED", 1);
        verify(jdbcTemplate).queryForObject(anyString(), rowMapperCaptor.capture(), eq(JOB_ID));

        final RowMapper<ExecutionCompletedOutboxPublisher.ExecutionCompletedCorrelation> mapper =
                rowMapperCaptor.getValue();
        final ResultSet rs = org.mockito.Mockito.mock(ResultSet.class);
        when(rs.getString("execution_id")).thenReturn(EXEC_ID.toString());
        when(rs.getString("organization_id")).thenReturn("11111111-1111-4111-8111-111111111111");
        when(rs.getString("traceparent")).thenReturn("00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01");
        when(rs.getString("request_id")).thenReturn("request-42");
        when(rs.getString("idempotency_key")).thenReturn("key-1");
        when(rs.getString("student_id")).thenReturn("s-1");
        when(rs.getString("course_id")).thenReturn("c-1");
        when(rs.getString("profile_id")).thenReturn("java21-junit");
        when(rs.getTimestamp("updated_at")).thenReturn(Timestamp.from(Instant.parse("2026-10-06T18:00:00Z")));
        when(rs.getString("attempt_id")).thenReturn("att-1");
        when(rs.getString("source_sha")).thenReturn(SHA);
        when(rs.getBigDecimal("score_earned")).thenReturn(new BigDecimal("100"));
        when(rs.getBigDecimal("score_max")).thenReturn(new BigDecimal("100"));
        when(rs.getString("runner_image")).thenReturn("ghcr.io/test/runner@sha256:" + "a".repeat(64));
        when(rs.getString("executor_kind")).thenReturn("LOCAL_DOCKER");
        when(rs.getInt("run_number")).thenReturn(2);
        when(rs.getString("failure_cause")).thenReturn("invalid_grading_config");
        when(rs.getString("result")).thenReturn("{\"status\":\"INFRA_ERROR\"}");

        final ExecutionCompletedOutboxPublisher.ExecutionCompletedCorrelation result = mapper.mapRow(rs, 1);
        assertThat(result).isNotNull();
        assertThat(result.runnerImageDigest()).isEqualTo("ghcr.io/test/runner@sha256:" + "a".repeat(64));
        assertThat(result.executorKind()).isEqualTo("LOCAL_DOCKER");
        assertThat(result.runNumber()).isEqualTo(2);
        assertThat(result.organizationId()).isEqualTo(UUID.fromString("11111111-1111-4111-8111-111111111111"));
        assertThat(result.traceparent()).startsWith("00-4bf92f");
        assertThat(result.requestId()).isEqualTo("request-42");
        assertThat(result.failureCause()).isEqualTo("invalid_grading_config");
        assertThat(result.resultJson()).isEqualTo("{\"status\":\"INFRA_ERROR\"}");
    }

    @Test
    @DisplayName("#555: the event of a re-run carries its run number, so it is not dropped as a duplicate")
    void publishIfClosedInsertsTheRunNumberOfARegrade() {
        final ExecutionCompletedOutboxPublisher.ExecutionCompletedCorrelation correlation =
                new ExecutionCompletedOutboxPublisher.ExecutionCompletedCorrelation(
                EXEC_ID,
                TestOrganizationIds.ORGANIZATION_ID,
                null,
                null,
                "idemp-key",
                "student-1",
                "course-1",
                "java21-junit",
                Timestamp.from(Instant.parse("2026-10-06T18:00:00Z")),
                "attempt-1",
                SHA,
                new BigDecimal("80.00"),
                new BigDecimal("100.00"),
                null,
                null,
                1,
                null,
                null,
                null
        );
        when(jdbcTemplate.queryForObject(anyString(), rowMapperCaptor.capture(), eq(JOB_ID)))
                .thenReturn(correlation);

        publisher.publishIfClosed(JOB_ID, "COMPLETED", 1);

        verify(jdbcTemplate).update(
                eq(ExecutionCompletedOutboxPublisher.INSERT_OUTBOX_SQL),
                any(UUID.class), eq(EXEC_ID),
                eq(TestOrganizationIds.ORGANIZATION_ID), isNull(), isNull(),
                eq("Execution"), eq("ExecutionCompleted"), anyString(), eq("PENDING"), eq(1));
        assertThat(ExecutionCompletedOutboxPublisher.INSERT_OUTBOX_SQL)
                .contains("ON CONFLICT (aggregate_id, type, run_number) WHERE type = 'ExecutionCompleted'");
    }

    @Test
    @DisplayName("HU-12.1-T2: includes failure_cause when status is INTERNAL_ERROR")
    void publishIfClosedIncludesFailureCauseWhenInternalError() {
        final ExecutionCompletedOutboxPublisher.ExecutionCompletedCorrelation correlation =
                new ExecutionCompletedOutboxPublisher.ExecutionCompletedCorrelation(
                EXEC_ID,
                TestOrganizationIds.ORGANIZATION_ID,
                null,
                null,
                "idemp-key",
                "student-1",
                "course-1",
                "java21-junit",
                Timestamp.from(Instant.parse("2026-10-06T18:00:00Z")),
                "attempt-1",
                SHA,
                null,
                null,
                null,
                null,
                0,
                "invalid_grading_config",
                null,
                null
        );
        when(jdbcTemplate.queryForObject(anyString(), rowMapperCaptor.capture(), eq(JOB_ID)))
                .thenReturn(correlation);

        final ArgumentCaptor<String> payloadCaptor = ArgumentCaptor.forClass(String.class);

        publisher.publishIfClosed(JOB_ID, "INTERNAL_ERROR", 1);

        verify(jdbcTemplate).update(
                eq(ExecutionCompletedOutboxPublisher.INSERT_OUTBOX_SQL),
                any(UUID.class), eq(EXEC_ID),
                eq(TestOrganizationIds.ORGANIZATION_ID), isNull(), isNull(),
                eq("Execution"), eq("ExecutionCompleted"),
                payloadCaptor.capture(), eq("PENDING"), eq(0));

        final String payload = payloadCaptor.getValue();
        assertThat(payload).contains("\"failureCause\":\"invalid_grading_config\"");
    }

    @Test
    @DisplayName("HU-12.2-T3: a scored run carries its run number and outcome GRADED in the event")
    void publishIfClosedIncludesRunNumberAndGradedOutcome() {
        final String payload = publishAndCapture(correlation(new BigDecimal("80.00"), new BigDecimal("100.00"), 3, null),
                "TIMEOUT", 3);

        assertThat(payload).contains("\"runNumber\":3");
        assertThat(payload).contains("\"outcome\":\"GRADED\"");
    }

    @Test
    @DisplayName("HU-12.2-T3: INTERNAL_ERROR carries outcome ERROR and run number 0 of the original run")
    void publishIfClosedIncludesErrorOutcomeWhenInternalError() {
        final String payload = publishAndCapture(correlation(null, null, 0, "download_failed"), "INTERNAL_ERROR", 0);

        assertThat(payload).contains("\"runNumber\":0");
        assertThat(payload).contains("\"outcome\":\"ERROR\"");
    }

    @Test
    @DisplayName("HU-12.2-T3: a run without a score that did not fail carries no outcome")
    void publishIfClosedOmitsOutcomeWithoutScore() {
        final String payload = publishAndCapture(correlation(null, null, 0, null), "COMPLETED", 0);

        assertThat(payload).contains("\"runNumber\":0");
        assertThat(payload).doesNotContain("outcome");
    }

    @Test
    @DisplayName("HU-12.3-T4: result JSON with explicit NOT_APPLICABLE carries outcome NOT_APPLICABLE")
    void publishIfClosedIncludesNotApplicableOutcome() {
        final ExecutionCompletedOutboxPublisher.ExecutionCompletedCorrelation correlation =
                new ExecutionCompletedOutboxPublisher.ExecutionCompletedCorrelation(
                EXEC_ID,
                TestOrganizationIds.ORGANIZATION_ID,
                null,
                null,
                "idemp-key",
                "student-1",
                "course-1",
                "java21-pmd",
                Timestamp.from(Instant.parse("2026-10-06T18:00:00Z")),
                "attempt-1",
                SHA,
                null,
                null,
                null,
                null,
                0,
                null,
                "{\"outcome\":\"NOT_APPLICABLE\"}",
                null
        );

        final String payload = publishAndCapture(correlation, "COMPLETED", 0);

        assertThat(payload).contains("\"runNumber\":0");
        assertThat(payload).contains("\"outcome\":\"NOT_APPLICABLE\"");
    }

    private static ExecutionCompletedOutboxPublisher.ExecutionCompletedCorrelation correlation(
            final BigDecimal earned, final BigDecimal max, final int runNumber, final String failureCause) {
        return new ExecutionCompletedOutboxPublisher.ExecutionCompletedCorrelation(
                EXEC_ID,
                TestOrganizationIds.ORGANIZATION_ID,
                null,
                null,
                "idemp-key",
                "student-1",
                "course-1",
                "java21-junit",
                Timestamp.from(Instant.parse("2026-10-06T18:00:00Z")),
                "attempt-1",
                SHA,
                earned,
                max,
                null,
                null,
                runNumber,
                failureCause,
                null,
                null
        );
    }

    private String publishAndCapture(final ExecutionCompletedOutboxPublisher.ExecutionCompletedCorrelation correlation,
                                     final String status, final int runNumber) {
        when(jdbcTemplate.queryForObject(anyString(), rowMapperCaptor.capture(), eq(JOB_ID)))
                .thenReturn(correlation);
        final ArgumentCaptor<String> payloadCaptor = ArgumentCaptor.forClass(String.class);

        publisher.publishIfClosed(JOB_ID, status, 1);

        verify(jdbcTemplate).update(
                eq(ExecutionCompletedOutboxPublisher.INSERT_OUTBOX_SQL),
                any(UUID.class), eq(EXEC_ID),
                eq(TestOrganizationIds.ORGANIZATION_ID), isNull(), isNull(),
                eq("Execution"), eq("ExecutionCompleted"), payloadCaptor.capture(), eq("PENDING"), eq(runNumber));
        return payloadCaptor.getValue();
    }
}
