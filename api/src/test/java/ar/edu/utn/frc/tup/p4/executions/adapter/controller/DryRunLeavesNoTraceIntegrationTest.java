package ar.edu.utn.frc.tup.p4.executions.adapter.controller;

import ar.edu.utn.frc.tup.p4.TestOrganizationIds;

import ar.edu.utn.frc.tup.p4.AbstractPostgresMigrationTest;
import ar.edu.utn.frc.tup.p4.executions.adapter.OutboxRelay;
import ar.edu.utn.frc.tup.p4.executions.domain.port.ExecutionCompletedEventPublisher;
import ar.edu.utn.frc.tup.p4.executions.domain.PublishOutcome;
import ar.edu.utn.frc.tup.p4.grading.adapter.GradingJobService;
import ar.edu.utn.frc.tup.p4.grading.domain.GradingJob;
import ar.edu.utn.frc.tup.p4.grading.domain.port.GradingJobWriter;
import ar.edu.utn.frc.tup.p4.security.TestServiceIdentity;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * A dry-run leaves no trace outside {@code grading_job} (HU-9.2-T9). Each of
 * the four closes of a job runs on a real dry-run and then the outbox relay
 * runs: no outbox row, no execution row and no Kafka message. A real
 * submission closed the same way is the positive control.
 */
@SpringBootTest
@ActiveProfiles("test")
class DryRunLeavesNoTraceIntegrationTest extends AbstractPostgresMigrationTest {

    private static final String DRY_RUN_ENDPOINT = "/api/sandbox/executions/dry-run";

    private static final String EXECUTIONS_ENDPOINT = "/api/sandbox/executions";

    private static final String SHA_40 = "3f9a1c2e4b5d6f708192a3b4c5d6e7f809102132";

    private static final String RUN_ID = "run-1";

    private static final String COMPLETED_RESULT = "{\"status\":\"COMPLETED\"}";

    private static final String INTERNAL_ERROR = "INTERNAL_ERROR";

    private static final String COUNT_OUTBOX = "SELECT COUNT(*) FROM outbox_messages";

    private static final String COUNT_EXECUTIONS = "SELECT COUNT(*) FROM executions";

    private static final String VALID_CONFIG = """
            schemaVersion: 1
            profile: java21-junit
            suites:
              - id: basicos
                name: "Casos basicos"
                points: 100
                select: { classes: ["ej4.BasicTest"] }
                scoring: proportional
            """;

    @Autowired
    private WebApplicationContext webApplicationContext;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private GradingJobService gradingJobService;

    @Autowired
    private GradingJobWriter gradingJobWriter;

    @Autowired
    private OutboxRelay outboxRelay;

    @Autowired
    private RecordingPublisher kafkaPublisher;

    private MockMvc mockMvc;

    @DynamicPropertySource
    static void datasourceProperties(final DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
        registry.add("spring.datasource.driverClassName", () -> "org.postgresql.Driver");
        registry.add("spring.jpa.database-platform", () -> "org.hibernate.dialect.PostgreSQLDialect");
        registry.add("spring.jpa.hibernate.ddl-auto", () -> "validate");
        registry.add("app.outbox.relay.fixed-delay-ms", () -> "600000");
    }

    @BeforeEach
    void setUp() {
        this.mockMvc = MockMvcBuilders.webAppContextSetup(webApplicationContext)
                .apply(SecurityMockMvcConfigurers.springSecurity())
                .build();
        jdbcTemplate.update("DELETE FROM outbox_messages");
        jdbcTemplate.update("DELETE FROM grading_job");
        jdbcTemplate.update("DELETE FROM executions");
        kafkaPublisher.reset();
    }

    @Test
    void aDryRunClosedByAcceptResultLeavesNoTrace() throws Exception {
        final String dryRunId = acceptADryRun();
        final long jobId = claimAsRunning(dryRunId);

        gradingJobService.acceptResult(jobId, RUN_ID, COMPLETED_RESULT, BigDecimal.TEN, BigDecimal.TEN);
        outboxRelay.relayPendingMessages();

        assertNoTrace(dryRunId, "COMPLETED");
    }

    @Test
    void aDryRunGivenUpWhilePendingLeavesNoTrace() throws Exception {
        final String dryRunId = acceptADryRun();
        final GradingJob job = GradingJob.pending(jobIdOf(dryRunId), UUID.fromString(dryRunId));
        job.markInfraFailed(Instant.now());

        assertThat(gradingJobWriter.markInfraFailed(job)).isTrue();
        outboxRelay.relayPendingMessages();

        assertNoTrace(dryRunId, INTERNAL_ERROR);
    }

    @Test
    void aDryRunGivenUpWhileDispatchedLeavesNoTrace() throws Exception {
        final String dryRunId = acceptADryRun();
        final long jobId = jobIdOf(dryRunId);
        jdbcTemplate.update("UPDATE grading_job SET state = 'DISPATCHED', dispatched_at = now() WHERE job_id = ?",
                jobId);
        final GradingJob job = GradingJob.dispatched(jobId, UUID.fromString(dryRunId));
        job.markInfraFailed(Instant.now());

        assertThat(gradingJobWriter.markInfraFailedFromDispatched(job)).isTrue();
        outboxRelay.relayPendingMessages();

        assertNoTrace(dryRunId, INTERNAL_ERROR);
    }

    @Test
    void aDryRunTimedOutWhileRunningLeavesNoTrace() throws Exception {
        final String dryRunId = acceptADryRun();
        final long jobId = claimAsRunning(dryRunId);
        final GradingJob job = GradingJob.running(jobId, UUID.fromString(dryRunId));
        job.markTimedOut(Instant.now());

        assertThat(gradingJobWriter.markTimedOutFromRunning(job)).isTrue();
        outboxRelay.relayPendingMessages();

        assertNoTrace(dryRunId, INTERNAL_ERROR);
    }

    @Test
    void aRealSubmissionProducesOneOutboxRowAndOneKafkaMessage() throws Exception {
        final String executionId = submitARealExecution();
        final long jobId = claimAsRunning(executionId);

        gradingJobService.acceptResult(jobId, RUN_ID, COMPLETED_RESULT, BigDecimal.TEN, BigDecimal.TEN);
        outboxRelay.relayPendingMessages();

        assertThat(count(COUNT_OUTBOX)).isEqualTo(1);
        assertThat(kafkaPublisher.records()).hasSize(1);
        assertOneCompletedEventFor(executionId);
    }

    @Test
    void aDryRunAndARealSubmissionClosedTogetherProduceExactlyOneEvent() throws Exception {
        final String dryRunId = acceptADryRun();
        final String executionId = submitARealExecution();
        final long dryRunJobId = claimAsRunning(dryRunId);
        final long realJobId = claimAsRunning(executionId);

        gradingJobService.acceptResult(dryRunJobId, RUN_ID, COMPLETED_RESULT, BigDecimal.TEN, BigDecimal.TEN);
        gradingJobService.acceptResult(realJobId, RUN_ID, COMPLETED_RESULT, BigDecimal.TEN, BigDecimal.TEN);
        outboxRelay.relayPendingMessages();

        assertThat(count(COUNT_OUTBOX)).isEqualTo(1);
        assertThat(count(COUNT_EXECUTIONS)).isEqualTo(1);
        assertOneCompletedEventFor(executionId);
    }

    private void assertNoTrace(final String dryRunId, final String publicStatus) throws Exception {
        assertThat(count(COUNT_OUTBOX)).isZero();
        assertThat(count(COUNT_EXECUTIONS)).isZero();
        assertThat(kafkaPublisher.records()).isEmpty();
        mockMvc.perform(asTeacher(get(DRY_RUN_ENDPOINT + "/{id}", dryRunId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value(publicStatus));
        mockMvc.perform(TestServiceIdentity.withServiceIdentity(get(EXECUTIONS_ENDPOINT + "/{id}", dryRunId)))
                .andExpect(status().isNotFound());
    }

    private void assertOneCompletedEventFor(final String executionId) throws Exception {
        final List<RecordingPublisher.Sent> sent = kafkaPublisher.records();
        assertThat(sent).hasSize(1);
        assertThat(sent.getFirst().executionId()).isEqualTo(executionId);
        assertThat(objectMapper.readTree(sent.getFirst().payloadJson()).get("event_type").asText())
                .isEqualTo("EXECUTION_COMPLETED");
    }

    /** Moves the job to RUNNING, claimed by {@link #RUN_ID}, the way the manifest claim leaves it. */
    private long claimAsRunning(final String executionId) {
        final long jobId = jobIdOf(executionId);
        jdbcTemplate.update("UPDATE grading_job SET state = 'RUNNING', dispatched_at = now(), claimed_at = now(), "
                + "claimed_run_id = ?, claimed_run_attempt = 1 WHERE job_id = ?", RUN_ID, jobId);
        return jobId;
    }

    private long jobIdOf(final String executionId) {
        final Long jobId = jdbcTemplate.queryForObject(
                "SELECT job_id FROM grading_job WHERE execution_id = ?::uuid", Long.class, executionId);
        assertThat(jobId).isNotNull();
        return jobId;
    }

    private String acceptADryRun() throws Exception {
        final String body = objectMapper.writeValueAsString(Map.of(
                "grading_config", VALID_CONFIG,
                "source", Map.of("repo", "docente/solucion", "sha", SHA_40),
                "tests", Map.of("repo", "docente/tests", "sha", SHA_40, "path", "challenges/ej1")));
        final MvcResult accepted = mockMvc.perform(asTeacher(post(DRY_RUN_ENDPOINT))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isAccepted())
                .andReturn();
        return objectMapper.readTree(accepted.getResponse().getContentAsString()).get("dry_run_id").asText();
    }

    private String submitARealExecution() throws Exception {
        final String studentId = "s-trace-" + UUID.randomUUID().toString().substring(0, 8);
        final String body = objectMapper.writeValueAsString(Map.of(
                "profile_id", "java21-junit",
                "student_id", studentId,
                "course_id", "course-1",
                "attempt_id", "attempt-" + studentId,
                "source", Map.of("repo", "alumno/solucion", "sha", SHA_40),
                "tests", Map.of("repo", "docente/tests", "sha", SHA_40, "path", "challenges/ej2")));
        final MvcResult accepted = mockMvc.perform(
                        TestServiceIdentity.withServiceIdentity(post(EXECUTIONS_ENDPOINT))
                                .header("Idempotency-Key", "trace:" + studentId)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(body))
                .andExpect(status().isAccepted())
                .andReturn();
        return objectMapper.readTree(accepted.getResponse().getContentAsString()).get("execution_id").asText();
    }

    private static MockHttpServletRequestBuilder asTeacher(final MockHttpServletRequestBuilder builder) {
        return builder
                .header("X-Principal-Type", "user")
                .header("X-User-Id", "11111111-1111-4111-8111-111111111122")
                .header("X-Organization-Id", TestOrganizationIds.ORGANIZATION_ID.toString())
                .header("X-User-Roles", "PROFESSOR");
    }

    private long count(final String sql) {
        final Long total = jdbcTemplate.queryForObject(sql, Long.class);
        return total == null ? 0 : total;
    }

    @TestConfiguration
    static class RecordingPublisherConfig {

        @Bean
        @Primary
        RecordingPublisher recordingPublisher() {
            return new RecordingPublisher();
        }
    }

    /** Stands in for Kafka: it confirms every message and keeps it. */
    static final class RecordingPublisher implements ExecutionCompletedEventPublisher {

        /** One message handed to the bus. */
        record Sent(String executionId, String payloadJson) { }

        private final List<Sent> sent = new CopyOnWriteArrayList<>();

        List<Sent> records() {
            return List.copyOf(sent);
        }

        void reset() {
            sent.clear();
        }

        @Override
        public PublishOutcome publishAndConfirm(final String executionId, final String payloadJson,
                                                final String organizationId, final String traceparent,
                                                final String requestId) {
            sent.add(new Sent(executionId, payloadJson));
            return PublishOutcome.CONFIRMED;
        }
    }
}
