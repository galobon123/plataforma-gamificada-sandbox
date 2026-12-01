package ar.edu.utn.frc.tup.p4.executions.adapter.controller;

import ar.edu.utn.frc.tup.p4.shared.config.MappersConfig;
import ar.edu.utn.frc.tup.p4.messaging.events.ExecutionCompletedData;
import ar.edu.utn.frc.tup.p4.messaging.events.ExecutionCompletedEvent;
import ar.edu.utn.frc.tup.p4.messaging.events.ExecutionCompletedPayload;
import ar.edu.utn.frc.tup.p4.messaging.events.PlatformEventEnvelope;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.type.filter.AssignableTypeFilter;

import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Properties;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Pins the snake_case HTTP wire contract: every multi-word component of an
 * HTTP record carries an explicit {@code @JsonProperty("snake_name")}; code
 * stays camelCase and no global naming strategy is used.
 *
 * <p>Two mappers, on purpose. The HTTP DTO tests use a Jackson 3 {@code JsonMapper}, the family Spring MVC
 * uses to serve HTTP (Boot's mapper). The Kafka and outbox tests
 * use the Jackson 2 bean of {@code MappersConfig}, which serializes the outbox row (camelCase) and the
 * Kafka message (snake_case, issue 273). The
 * rejection of unknown keys over HTTP is pinned by {@code CreateExecutionIntegrationTest}, not here.
 *
 * <p>The scanned packages are derived from {@code springdoc.packages-to-scan} plus the domain port package and the grading agent's
 * controller package.
 * Bodies built from a {@code Map} (GatewayDiagnosticsController, health details) cannot be seen by a record
 * scan: they are pinned by {@code GatewayDiagnosticsControllerTest}.
 */
class SnakeCaseContractTest {

    /**
     * Packages whose records are classified: the springdoc packages (where the controllers and their DTOs
     * live, read from {@code application.properties}) plus the domain port package. A package that does not
     * exist yields no records.
     */
    private static final List<String> SCANNED_PACKAGES = scannedPackages();

    /**
     * Records that are NOT HTTP bodies, each with the reason it is exempt. A new record that is neither
     * an HTTP DTO (see {@link #isHttpType}) nor listed here fails the guard.
     */
    private static final Set<Class<?>> NON_HTTP_RECORDS = Set.of(
            // Query-string parameters of the teacher list, not a JSON body: each name is bound with
            // @BindParam in snake_case and TeacherExecutionsIntegrationTest pins the wire names.
            TeacherExecutionsParams.class,
            // Internal holder ExecutionResponse.from reads field by field; it is never serialized and its
            // values reach the wire only through ExecutionResponse's own @JsonProperty components.
            RunMetadata.class);

    /** Code source of production classes: scanned records living elsewhere are test doubles. */
    private static final String PRODUCTION_LOCATION = CreateExecutionRequest.class.getProtectionDomain()
            .getCodeSource().getLocation().toString();

    /** Binary name of a test double record living in a scanned package. */
    private static final String TEST_DOUBLE_RECORD = "ar.edu.utn.frc.tup.p4.executions.adapter.controller"
            + ".ExecutionNotificationHu10IntegrationTest$RecordingExecutionCompletedPublisher$Record";

    /** The HTTP records found by scanning, minus the explicit exclusions. */
    private static final List<Class<?>> HTTP_TYPES = scanHttpTypes();

    /** Jackson 2 mapper of the outbox contract (the application's own configuration). */
    private final ObjectMapper mapper = new MappersConfig().objectMapper();

    /** Jackson 3 mapper: the family Spring MVC uses to serve HTTP. */
    private final tools.jackson.databind.json.JsonMapper httpMapper =
            tools.jackson.databind.json.JsonMapper.builder().build();

    /** HU-3.1-T3: the manifest wire record of the grading agent is classified and checked too. */
    @Test
    void scanFindsTheGradingManifestRecords() {
        assertThat(HTTP_TYPES).contains(
                ar.edu.utn.frc.tup.p4.grading.adapter.controller.GradingManifestResponse.class,
                ar.edu.utn.frc.tup.p4.grading.adapter.controller.GradingManifestResponse.LimitsResponse.class,
                ar.edu.utn.frc.tup.p4.grading.adapter.controller.GradingManifestResponse.SuiteResponse.class);
    }

    /** HU-9.2-T2 and T6: the dry-run DTOs are classified and checked too. */
    @Test
    void scanFindsTheDryRunRecords() {
        assertThat(HTTP_TYPES).contains(DryRunRequest.class, DryRunAcceptedResponse.class, DryRunResponse.class,
                DryRunGradeResponse.class, DryRunSuiteResponse.class);
    }

    /**
     * Fails when a record in the scanned packages is neither a known HTTP DTO nor an allowlisted non-HTTP
     * record, so a new DTO cannot slip past the snake_case check unclassified.
     */
    @Test
    void everyScannedRecordIsClassified() {
        final List<String> unclassified = scanRecords().stream()
                .filter(type -> !isHttpType(type) && !NON_HTTP_RECORDS.contains(type))
                .map(Class::getName)
                .toList();
        assertThat(unclassified)
                .as("Unclassified record(s): name them *Request/*Response (HTTP DTO, checked for"
                        + " @JsonProperty) or add them to NON_HTTP_RECORDS with a reason")
                .isEmpty();
    }

    /** Floor so a broken scan (wrong package, filter) cannot make the guard vacuous. */
    @Test
    void scanFindsTheKnownHttpRecords() {
        assertThat(HTTP_TYPES).hasSizeGreaterThanOrEqualTo(8)
                .contains(CreateExecutionRequest.class, CreateExecutionRequest.SourceRequest.class,
                        CreateExecutionRequest.TestsRequest.class);
    }

    /** Pins the test-double exclusion: the double exists, yet the scan leaves it out while keeping production. */
    @Test
    void scanExcludesTestDoublesButKeepsProductionRecords() throws ClassNotFoundException {
        final Class<?> testDouble = Class.forName(TEST_DOUBLE_RECORD);
        assertThat(testDouble.isRecord()).isTrue();
        assertThat(scanRecords()).doesNotContain(testDouble)
                .contains(CreateExecutionRequest.class);
    }

    @Test
    void everyMultiWordComponentDeclaresItsSnakeCaseWireName() throws NoSuchMethodException {
        final List<String> violations = new ArrayList<>();
        for (Class<?> type : HTTP_TYPES) {
            for (var component : type.getRecordComponents()) {
                final String expected = component.getName()
                        .replaceAll("([a-z0-9])([A-Z])", "$1_$2").toLowerCase(Locale.ROOT);
                if (expected.equals(component.getName())) {
                    continue;
                }
                final JsonProperty annotation = component.getAccessor().getAnnotation(JsonProperty.class);
                if (annotation == null || !expected.equals(annotation.value())) {
                    violations.add(type.getSimpleName() + "." + component.getName()
                            + " -> expected @JsonProperty(\"" + expected + "\")");
                }
            }
        }
        assertThat(violations).isEmpty();
    }

    /** Serializes with the Jackson 3 HTTP mapper. */
    @Test
    void responsesSerializeWithSnakeCaseKeysOnly() throws Exception {
        final tools.jackson.databind.JsonNode accepted = httpMapper.valueToTree(new ExecutionAcceptedResponse("e1", "QUEUED"));
        assertThat(accepted.propertyNames()).containsExactlyInAnyOrder(
                "execution_id", "status");

        final tools.jackson.databind.JsonNode execution = httpMapper.valueToTree(new ExecutionResponse("e1", "COMPLETED",
                new RawResultResponse("out", "err", List.of(), 0)));
        assertThat(execution.has("execution_id")).isTrue();
        assertThat(execution.has("executionId")).isFalse();
        assertThat(execution.get("result").has("exit_code")).isTrue();
        assertThat(execution.get("result").has("exitCode")).isFalse();
    }

    /** HU-1.1-T1: the repo + sha body binds from snake_case keys (attempt_id, source, tests). */
    @Test
    void sourceRequestDeserializesFromSnakeCaseKeys() throws Exception {
        final CreateExecutionRequest request = httpMapper.readValue("""
                {"profile_id":"java21-junit","student_id":"s1","course_id":"c1",
                 "attempt_id":"att-1",
                 "source":{"repo":"tpi-org/alumno-123-ej4",
                           "sha":"3f9a1c2e4b5d6f708192a3b4c5d6e7f809102132"},
                 "tests":{"repo":"tpi-org/private-tests",
                          "sha":"8b7d1a2e3f4c5b6a7988976655443322110ffeed",
                          "path":"challenges/ej4"}}""",
                CreateExecutionRequest.class);
        assertThat(request.attemptId()).isEqualTo("att-1");
        assertThat(request.source().repo()).isEqualTo("tpi-org/alumno-123-ej4");
        assertThat(request.source().sha()).isEqualTo("3f9a1c2e4b5d6f708192a3b4c5d6e7f809102132");
        assertThat(request.tests().repo()).isEqualTo("tpi-org/private-tests");
        assertThat(request.tests().sha()).isEqualTo("8b7d1a2e3f4c5b6a7988976655443322110ffeed");
        assertThat(request.tests().path()).isEqualTo("challenges/ej4");
    }

    /**
     * The stored outbox row (CloudEvents {@code data}) stays camelCase so rows persisted before issue 273 keep
     * deserializing; the Kafka wire is snake_case through {@code ExecutionCompletedPayload} (see below).
     */
    @Test
    void storedOutboxEventDataStaysCamelCase() {
        final ExecutionCompletedEvent event = ExecutionCompletedEvent.create(new ExecutionCompletedData(
                "11111111-1111-4111-8111-111111111111", "k1", "s1", "c1", "COMPLETED", "java",
                "2026-10-05T00:00:00Z"));

        final JsonNode data = mapper.valueToTree(event).get("data");

        assertThat(data.fieldNames()).toIterable().containsExactlyInAnyOrder(
                "executionId", "idempotencyKey", "studentId", "courseId", "status", "profileId", "finishedAt");
        assertThat(data.has("execution_id")).isFalse();
        assertThat(data.has("student_id")).isFalse();
    }

    /** HU-7.1-T2: the fields of the repo + sha path are camelCase in the stored outbox row, like the rest of it. */
    @Test
    void storedOutboxGradingFieldsStayCamelCase() {
        final ExecutionCompletedEvent event = ExecutionCompletedEvent.create(new ExecutionCompletedData(
                "11111111-1111-4111-8111-111111111111", "k1", "s1", "c1", "COMPLETED", "java",
                "2026-10-06T00:00:00Z", "attempt-1", "3f9a1c2e4b5d6f708192a3b4c5d6e7f809102132",
                new ExecutionCompletedData.Score(new BigDecimal("87.50"), new BigDecimal("100"))));

        final JsonNode data = mapper.valueToTree(event).get("data");

        assertThat(data.fieldNames()).toIterable().containsExactlyInAnyOrder(
                "executionId", "idempotencyKey", "studentId", "courseId", "status", "profileId", "finishedAt",
                "attemptId", "sha", "score");
        assertThat(data.get("score").fieldNames()).toIterable().containsExactlyInAnyOrder("earned", "max");
        assertThat(data.has("attempt_id")).isFalse();
    }

    /** Issue 273: the published Kafka message is snake_case only, with the same mapper (no naming strategy). */
    @Test
    void kafkaWirePayloadAndEnvelopeUseSnakeCaseKeysOnly() {
        final ExecutionCompletedData data = new ExecutionCompletedData(
                "11111111-1111-4111-8111-111111111111", "k1", "s1", "c1", "COMPLETED", "java",
                "2026-10-06T00:00:00Z", "attempt-1", "3f9a1c2e4b5d6f708192a3b4c5d6e7f809102132",
                new ExecutionCompletedData.Score(new BigDecimal("87.50"), new BigDecimal("100")));

        final JsonNode message = mapper.valueToTree(new PlatformEventEnvelope<>(
                "7d2c5e1a-9b3f-4c8d-a1e2-3f4b5c6d7e8f", "EXECUTION_COMPLETED", 1, "2026-10-06T00:00:01Z",
                "tema-06-sandbox-service", ExecutionCompletedPayload.from(data)));

        assertThat(message.fieldNames()).toIterable().containsExactlyInAnyOrder(
                "event_id", "event_type", "event_version", "timestamp", "producer", "payload");
        assertThat(message.get("payload").fieldNames()).toIterable().containsExactlyInAnyOrder(
                "execution_id", "idempotency_key", "student_id", "course_id", "status", "profile_id",
                "finished_at", "attempt_id", "sha", "score");
        assertThat(message.get("payload").get("score").fieldNames()).toIterable()
                .containsExactlyInAnyOrder("earned", "max");
    }

    /** Every multi-word component of the Kafka wire records, groups included, declares its snake_case name. */
    @Test
    void kafkaWireRecordsDeclareTheirSnakeCaseNames() {
        final List<String> violations = new ArrayList<>();
        for (Class<?> type : List.of(PlatformEventEnvelope.class, ExecutionCompletedPayload.class,
                ExecutionCompletedPayload.Correlation.class, ExecutionCompletedPayload.Run.class,
                ExecutionCompletedPayload.Grading.class, ExecutionCompletedPayload.Score.class)) {
            for (var component : type.getRecordComponents()) {
                final String expected = component.getName()
                        .replaceAll("([a-z0-9])([A-Z])", "$1_$2").toLowerCase(Locale.ROOT);
                final JsonProperty annotation = component.getAccessor().getAnnotation(JsonProperty.class);
                final boolean ok = expected.equals(component.getName())
                        || annotation != null && expected.equals(annotation.value());
                if (!ok) {
                    violations.add(type.getSimpleName() + "." + component.getName());
                }
            }
        }
        assertThat(violations).isEmpty();
    }

    /** HTTP DTO: named *Request/*Response, or nested inside one (e.g. {@code Limits}). */
    private static boolean isHttpType(final Class<?> type) {
        for (Class<?> c = type; c != null; c = c.getEnclosingClass()) {
            if (c.getSimpleName().endsWith("Request") || c.getSimpleName().endsWith("Response")) {
                return true;
            }
        }
        return false;
    }

    private static List<String> scannedPackages() {
        final Properties properties = new Properties();
        try (InputStream in = SnakeCaseContractTest.class.getClassLoader()
                .getResourceAsStream("application.properties")) {
            properties.load(in);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        final Set<String> packages = new LinkedHashSet<>();
        for (String pkg : properties.getProperty("springdoc.packages-to-scan", "").split(",")) {
            if (!pkg.isBlank()) {
                packages.add(pkg.trim());
            }
        }
        packages.add("ar.edu.utn.frc.tup.p4.executions.domain.port");
        // HU-3.1-T3: the grading agent's wire records; T2 decides whether springdoc exposes them.
        packages.add("ar.edu.utn.frc.tup.p4.grading.adapter.controller");
        return List.copyOf(packages);
    }

    private static List<Class<?>> scanRecords() {
        final ClassPathScanningCandidateComponentProvider scanner =
                new ClassPathScanningCandidateComponentProvider(false);
        scanner.addIncludeFilter(new AssignableTypeFilter(Record.class));
        final List<Class<?>> records = new ArrayList<>();
        for (String pkg : SCANNED_PACKAGES) {
            for (BeanDefinition definition : scanner.findCandidateComponents(pkg)) {
                try {
                    final Class<?> type = Class.forName(definition.getBeanClassName());
                    // Test doubles living in the same packages are not part of the production contract.
                    if (PRODUCTION_LOCATION.equals(type.getProtectionDomain().getCodeSource().getLocation().toString())) {
                        records.add(type);
                    }
                } catch (ClassNotFoundException e) {
                    throw new IllegalStateException(e);
                }
            }
        }
        return records;
    }

    private static List<Class<?>> scanHttpTypes() {
        return scanRecords().stream().filter(SnakeCaseContractTest::isHttpType).toList();
    }
}
