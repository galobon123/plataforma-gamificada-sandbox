package ar.edu.utn.frc.tup.p4.executions.adapter.controller;

import ar.edu.utn.frc.tup.p4.TestOrganizationIds;

import ar.edu.utn.frc.tup.p4.AbstractPostgresMigrationTest;
import ar.edu.utn.frc.tup.p4.testbuilder.OutboxMessageEntityTestBuilder;
import ar.edu.utn.frc.tup.p4.executions.adapter.OutboxRelay;
import ar.edu.utn.frc.tup.p4.executions.adapter.persistence.ExecutionEntity;
import ar.edu.utn.frc.tup.p4.executions.adapter.persistence.OutboxMessageEntity;
import ar.edu.utn.frc.tup.p4.executions.adapter.persistence.SpringDataExecutionRepository;
import ar.edu.utn.frc.tup.p4.executions.adapter.persistence.SpringDataOutboxRepository;
import ar.edu.utn.frc.tup.p4.executions.domain.Execution;
import ar.edu.utn.frc.tup.p4.executions.domain.ExecutionStatus;
import ar.edu.utn.frc.tup.p4.executions.domain.port.ExecutionCompletedEventPublisher;
import ar.edu.utn.frc.tup.p4.executions.domain.PublishOutcome;
import ar.edu.utn.frc.tup.p4.messaging.events.ExecutionCompletedData;
import ar.edu.utn.frc.tup.p4.messaging.events.ExecutionCompletedEvent;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import ar.edu.utn.frc.tup.p4.security.TestServiceIdentity;
import org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Pruebas de integración para HU-10 (T-10-07, Taiga #1489) en el módulo api:
 * <ul>
 *   <li>Escenario 1 (CA1, CA2, CA3): Aviso al terminar una ejecución y consulta del resultado vía GET.</li>
 *   <li>Escenario 2 (CA4): Aviso retenido en outbox con bus caído y publicación automática al volver.</li>
 *   <li>Emisión y consulta de eventos terminales ante INTERNAL_ERROR (CA6).</li>
 * </ul>
 */
@SpringBootTest
@ActiveProfiles("test")
@SuppressWarnings({"PMD.TooManyStaticImports", "PMD.AvoidDuplicateLiterals"})
class ExecutionNotificationHu10IntegrationTest extends AbstractPostgresMigrationTest {

    @Autowired
    private WebApplicationContext webApplicationContext;

    @Autowired
    private SpringDataExecutionRepository executionRepository;

    @Autowired
    private SpringDataOutboxRepository outboxRepository;

    @Autowired
    private OutboxRelay outboxRelay;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private RecordingExecutionCompletedPublisher kafkaPublisher;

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
        // Short backoff (issue #563): the test drives the relay by hand and must not wait the default 5 s.
        registry.add("app.outbox.relay.retry-initial-delay-ms", () -> "50");
        registry.add("app.outbox.relay.retry-max-delay-ms", () -> "50");
    }

    @BeforeEach
    void setUp() {
        this.mockMvc = MockMvcBuilders.webAppContextSetup(this.webApplicationContext)
                .apply(SecurityMockMvcConfigurers.springSecurity())
                .defaultRequest(TestServiceIdentity.withServiceIdentity(get("/")))
                .build();
        outboxRepository.deleteAll();
        executionRepository.deleteAll();
        kafkaPublisher.reset();
    }

    /**
     * Escenario 1: Aviso al terminar una ejecución (CA1, CA2, CA3).
     * Dado que una ejecución está en RUNNING y el worker persiste COMPLETED junto con el evento en outbox,
     * el relay publica ExecutionCompleted en Kafka con partition key executionId y sin salida cruda,
     * y T05 consulta GET /api/sandbox/executions/{id} obteniendo el estado terminal y la salida cruda.
     */
    @Test
    @DisplayName("Escenario 1: worker persiste COMPLETED, relay publica aviso en Kafka sin salida y T05 consulta por GET")
    void avisoAlTerminarUnaEjecucion_publicaExecutionCompletedSinSalidaCruda_yT05ObtieneSalidaCrudaPorGet()
            throws Exception {
        final UUID executionId = UUID.randomUUID();
        final String stdout = "Tests run: 5, Failures: 0, Errors: 0";
        final String stderr = "WARNING: Unused variable";
        final String reportsJson = "[{\"name\":\"report.txt\",\"content\":\"dGVzdA==\"}]";

        // 1. Ejecución persistida en estado terminal COMPLETED con salida cruda
        saveExecution(executionId, "sub-hu10-sc1", ExecutionStatus.COMPLETED, stdout, stderr, reportsJson, 0);

        // 2. Evento outbox insertado en la misma transacción (CloudEvents 1.0 liviano, sin stdout ni reports)
        final OutboxMessageEntity outboxEntry = saveExecutionCompletedOutbox(executionId, "sub-hu10-sc1", "COMPLETED");

        // 3. Relay procesa filas pendientes
        outboxRelay.relayPendingMessages();

        // Verificación Kafka (CA1 y CA2)
        assertThat(kafkaPublisher.getPublishedRecords()).hasSize(1);
        final RecordingExecutionCompletedPublisher.Record sentRecord = kafkaPublisher.getPublishedRecords().getFirst();
        assertThat(sentRecord.executionId()).isEqualTo(executionId.toString());

        final JsonNode envelope = objectMapper.readTree(sentRecord.payloadJson());
        assertThat(fieldNamesOf(envelope)).containsExactlyInAnyOrder(
                "event_id", "event_type", "event_version", "timestamp", "producer", "payload", "organization_id");
        assertThat(envelope.get("event_type").asText()).isEqualTo("EXECUTION_COMPLETED");
        assertThat(envelope.get("event_version").asInt()).isEqualTo(1);
        assertThat(envelope.get("producer").asText()).isEqualTo("tema-06-sandbox-service");
        assertThat(envelope.get("organization_id").asText())
                .isEqualTo(TestOrganizationIds.ORGANIZATION_ID.toString());
        assertThat(isValidUtcInstant(envelope.get("timestamp").asText())).isTrue();

        final OutboxMessageEntity storedRow = outboxRepository.findById(outboxEntry.getId()).orElseThrow();
        final JsonNode storedCloudEvent = objectMapper.readTree(storedRow.getPayload());
        assertThat(envelope.get("event_id").asText()).isEqualTo(storedCloudEvent.get("id").asText());

        final JsonNode data = envelope.get("payload");
        assertThat(data.get("execution_id").asText()).isEqualTo(executionId.toString());
        assertThat(data.get("status").asText()).isEqualTo("COMPLETED");
        assertThat(data.get("idempotency_key").asText()).isEqualTo("sub-hu10-sc1");
        assertThat(data.get("student_id").asText()).isEqualTo("student-1");
        assertThat(data.get("course_id").asText()).isEqualTo("course-1");
        assertThat(data.get("organization_id").asText())
                .isEqualTo(TestOrganizationIds.ORGANIZATION_ID.toString());
        assertThat(data.get("profile_id").asText()).isEqualTo("java21-junit");
        assertThat(data.hasNonNull("finished_at")).isTrue();

        // Nota CA2: la fila de outbox conserva el sobre CloudEvents 1.0 sin cambios (formato interno);
        // el relay construye el sobre de plataforma de seis campos (issue #122) recién al enviarlo a Kafka.
        // La verificación de que el evento en outbox se genera sin salida cruda ni reportes
        // corresponde al código de producción del worker (validada en JdbcExecutionCompletedPublisherIntegrationTest).

        // Verificación Outbox: marcado como publicado
        final OutboxMessageEntity outboxEntity = outboxRepository.findById(outboxEntry.getId()).orElseThrow();
        assertThat(outboxEntity.getPublishedAt()).isNotNull();
        assertThat(outboxEntity.getStatus()).isEqualTo("PUBLISHED");

        // 4. Verificación GET /api/sandbox/executions/{id} por T05 (CA2)
        mockMvc.perform(get("/api/sandbox/executions/{id}", executionId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("COMPLETED"))
                .andExpect(jsonPath("$.result").exists())
                .andExpect(jsonPath("$.result.stdout").value(stdout))
                .andExpect(jsonPath("$.result.stderr").value(stderr))
                .andExpect(jsonPath("$.result.exit_code").value(0))
                .andExpect(jsonPath("$.result.reports[0].name").value("report.txt"))
                .andExpect(jsonPath("$.result.reports[0].content").value("dGVzdA=="));
    }

    /**
     * Escenario 2: Aviso retenido con el bus caído (CA4).
     * Dado que el bus de eventos de la plataforma (Kafka) está inaccesible:
     * cuando una ejecución llega a estado terminal, el evento queda retenido en outbox_messages
     * y el evento ExecutionCompleted se publica cuando el bus vuelve.
     */
    @Test
    @DisplayName("Escenario 2: bus caido retiene ExecutionCompleted en outbox y publica al recuperar")
    void avisoRetenidoConElBusCaido_retieneEventoEnOutbox_yPublicaAlRecuperar()
            throws Exception {
        final UUID executionId = UUID.randomUUID();

        // 1. Bus Kafka inaccesible
        kafkaPublisher.setAvailable(false);

        // Fila 1: ExecutionCompleted terminal
        saveExecution(executionId, "sub-hu10-sc2", ExecutionStatus.TIMEOUT, "", "Time limit exceeded", null, null);
        final OutboxMessageEntity outboxCompleted = saveExecutionCompletedOutbox(executionId, "sub-hu10-sc2", "TIMEOUT");

        // 2. Ejecutar relay con Kafka caído
        outboxRelay.relayPendingMessages();

        // Verificaciones con Kafka caído (CA4)
        final OutboxMessageEntity pendingCompleted = outboxRepository.findById(outboxCompleted.getId()).orElseThrow();
        assertThat(pendingCompleted.getPublishedAt())
                .as("ExecutionCompleted debe quedar retenido en outbox mientras el bus esté caído")
                .isNull();

        assertThat(kafkaPublisher.getPublishedRecords()).isEmpty();

        // 3. El bus Kafka se recupera
        kafkaPublisher.setAvailable(true);

        // 4. El siguiente ciclo del relay publica el evento retenido, una vez vencido el backoff (issue #563)
        await().atMost(Duration.ofSeconds(10)).pollInterval(Duration.ofMillis(50)).untilAsserted(() -> {
            outboxRelay.relayPendingMessages();
            final OutboxMessageEntity publishedCompleted =
                    outboxRepository.findById(outboxCompleted.getId()).orElseThrow();
            assertThat(publishedCompleted.getPublishedAt())
                    .as("ExecutionCompleted debe publicarse en Kafka una vez recuperado el bus")
                    .isNotNull();
        });

        assertThat(kafkaPublisher.getPublishedRecords()).hasSize(1);
        assertThat(kafkaPublisher.getPublishedRecords().getFirst().executionId()).isEqualTo(executionId.toString());
    }

    /**
     * Validación de CA6 (API): Relay publica evento y GET devuelve stderr para una ejecución en INTERNAL_ERROR.
     * Cuando una ejecución queda en INTERNAL_ERROR (por ejemplo por DLQ o watchdog)
     * con su correspondiente evento en outbox, el relay lo publica en Kafka y la consulta
     * GET devuelve el detalle de error en stderr.
     */
    @Test
    @DisplayName("CA6 (API): relay publica y GET devuelve stderr para INTERNAL_ERROR")
    void relayPublicaYGetDevuelveStderrParaInternalError()
            throws Exception {
        final UUID executionId = UUID.randomUUID();
        final String errorReason = "Ejecución superó el timeout máximo de 60s";

        saveExecution(executionId, "sub-hu10-internal", ExecutionStatus.INTERNAL_ERROR, "", errorReason, null, null);
        final OutboxMessageEntity outboxEntry = saveExecutionCompletedOutbox(executionId, "sub-hu10-internal", "INTERNAL_ERROR");

        outboxRelay.relayPendingMessages();

        assertThat(kafkaPublisher.getPublishedRecords()).hasSize(1);
        final RecordingExecutionCompletedPublisher.Record sentRecord = kafkaPublisher.getPublishedRecords().getFirst();
        assertThat(sentRecord.executionId()).isEqualTo(executionId.toString());

        final JsonNode envelope = objectMapper.readTree(sentRecord.payloadJson());
        assertThat(envelope.get("payload").get("status").asText()).isEqualTo("INTERNAL_ERROR");

        final OutboxMessageEntity outbox = outboxRepository.findById(outboxEntry.getId()).orElseThrow();
        assertThat(outbox.getPublishedAt()).isNotNull();

        mockMvc.perform(get("/api/sandbox/executions/{id}", executionId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("INTERNAL_ERROR"))
                .andExpect(jsonPath("$.result").exists())
                .andExpect(jsonPath("$.result.stderr").value(errorReason));
    }

    private void saveExecution(final UUID id, final String idempotencyKey, final ExecutionStatus status,
                               final String stdout, final String stderr, final String reports, final Integer exitCode) {
        final Execution execution = Execution.reconstitute(new ar.edu.utn.frc.tup.p4.executions.domain.ExecutionSnapshot(
                id.toString(),
                new ar.edu.utn.frc.tup.p4.executions.domain.ExecutionIdentity(
                        idempotencyKey, "java21-junit", "student-1", "course-1",
                        TestOrganizationIds.ORGANIZATION_ID, null, null),
                "fingerprint",
                status
        ));
        final ExecutionEntity entity = ExecutionEntity.fromDomain(execution);
        entity.setStatus(status.name());
        entity.setStdout(stdout);
        entity.setStderr(stderr);
        entity.setReports(reports);
        entity.setToolExitCode(exitCode);
        executionRepository.save(entity);
    }

    private OutboxMessageEntity saveExecutionCompletedOutbox(final UUID id, final String idempotencyKey, final String status)
            throws Exception {
        final ExecutionCompletedEvent event = ExecutionCompletedEvent.create(new ExecutionCompletedData(
                id.toString(),
                idempotencyKey,
                "student-1",
                "course-1",
                status,
                "java21-junit",
                Instant.now().toString()
        ));
        final String payload = objectMapper.writeValueAsString(event);
        final OutboxMessageEntity entity = OutboxMessageEntityTestBuilder.pending(id, "ExecutionCompleted", payload);
        return outboxRepository.save(entity);
    }

    private Set<String> fieldNamesOf(final JsonNode node) {
        final Set<String> names = new HashSet<>();
        node.fieldNames().forEachRemaining(names::add);
        return names;
    }

    private boolean isValidUtcInstant(final String candidate) {
        try {
            Instant.parse(candidate);
            return candidate.endsWith("Z") || candidate.endsWith("z");
        } catch (DateTimeParseException ex) {
            return false;
        }
    }

    @TestConfiguration
    static class TestConfig {

        @Bean
        @Primary
        RecordingExecutionCompletedPublisher recordingExecutionCompletedPublisher() {
            return new RecordingExecutionCompletedPublisher();
        }
    }

    /**
     * Doble controlable de {@link ExecutionCompletedEventPublisher} que registra registros enviados
     * y permite simular caídas de conectividad con Kafka.
     */
    static final class RecordingExecutionCompletedPublisher implements ExecutionCompletedEventPublisher {

        record Record(String executionId, String payloadJson) {}

        private final List<Record> publishedRecords = new CopyOnWriteArrayList<>();
        private volatile boolean available = true;

        void setAvailable(final boolean available) {
            this.available = available;
        }

        List<Record> getPublishedRecords() {
            return List.copyOf(publishedRecords);
        }

        void reset() {
            publishedRecords.clear();
            available = true;
        }

        @Override
        public PublishOutcome publishAndConfirm(final String executionId, final String payloadJson,
                                                final String organizationId, final String traceparent,
                                                final String requestId) {
            if (!available) {
                return PublishOutcome.BROKER_UNAVAILABLE;
            }
            publishedRecords.add(new Record(executionId, payloadJson));
            return PublishOutcome.CONFIRMED;
        }
    }
}
