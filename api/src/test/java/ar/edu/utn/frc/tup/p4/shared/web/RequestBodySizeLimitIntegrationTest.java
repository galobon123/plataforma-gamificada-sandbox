package ar.edu.utn.frc.tup.p4.shared.web;

import ar.edu.utn.frc.tup.p4.TestOrganizationIds;

import ar.edu.utn.frc.tup.p4.AbstractPostgresTest;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.io.ByteArrayInputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Issue #326 end to end on the embedded Tomcat: the dry-run body is capped at
 * {@code app.api.max-request-body-bytes} (1 MiB), whether it declares its
 * length or arrives chunked, and the largest legit draft still fits.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class RequestBodySizeLimitIntegrationTest extends AbstractPostgresTest {

    private static final String ENDPOINT = "/api/sandbox/executions/dry-run";

    private static final String SHA_40 = "3f9a1c2e4b5d6f708192a3b4c5d6e7f809102132";

    /** Over the 1 MiB cap, under the 2 MiB swallow size: the client reads the 413. */
    private static final int OVER_CAP = 1_572_864;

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

    @LocalServerPort
    private int port;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    @DynamicPropertySource
    static void configureProperties(final DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
        registry.add("spring.datasource.driver-class-name", () -> "org.postgresql.Driver");
        registry.add("spring.jpa.database-platform", () -> "org.hibernate.dialect.PostgreSQLDialect");
        registry.add("spring.jpa.hibernate.ddl-auto", () -> "validate");
        registry.add("spring.flyway.enabled", () -> "true");
        registry.add("spring.flyway.user", postgres::getUsername);
        registry.add("spring.flyway.password", postgres::getPassword);
    }

    @BeforeAll
    static void runMigrations() {
        Flyway.configure()
                .dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
                .locations("classpath:db/migration")
                .cleanDisabled(false)
                .load()
                .migrate();
    }

    @Test
    @DisplayName("Un body con Content-Length sobre el tope responde 413 PAYLOAD_TOO_LARGE y no crea el job")
    void rejectsADeclaredLengthOverTheCap() throws Exception {
        final String teacher = newTeacher();
        final byte[] body = body(VALID_CONFIG + "#" + "x".repeat(OVER_CAP));

        final HttpResponse<String> response = client.send(
                asTeacher(teacher).POST(HttpRequest.BodyPublishers.ofByteArray(body)).build(),
                HttpResponse.BodyHandlers.ofString());

        assertPayloadTooLarge(response);
        assertThat(countJobs(teacher)).isZero();
    }

    @Test
    @DisplayName("Un body chunked sobre el tope responde 413 PAYLOAD_TOO_LARGE y no crea el job")
    void rejectsAChunkedBodyOverTheCap() throws Exception {
        final String teacher = newTeacher();
        final byte[] body = body(VALID_CONFIG + "#" + "x".repeat(OVER_CAP));

        // ofInputStream has no known length: the client sends it chunked.
        final HttpResponse<String> response = client.send(
                asTeacher(teacher).POST(HttpRequest.BodyPublishers.ofInputStream(
                        () -> new ByteArrayInputStream(body))).build(),
                HttpResponse.BodyHandlers.ofString());

        assertPayloadTooLarge(response);
        assertThat(countJobs(teacher)).isZero();
    }

    @Test
    @DisplayName("El borrador mas grande que se acepta, con todo escapado en JSON, entra bajo el tope")
    void acceptsTheLargestLegitDraftWithEveryCharacterEscaped() throws Exception {
        final String teacher = newTeacher();
        // Each line is 128 bytes of YAML and 256 bytes of JSON: '"' and '\n' escape to two.
        final String line = "#" + "\"".repeat(126) + "\n";
        final int lines = (256 * 1024 - VALID_CONFIG.length()) / line.length();
        final byte[] body = body(VALID_CONFIG + line.repeat(lines));
        assertThat(body.length).isGreaterThan(500 * 1024);

        final HttpResponse<String> response = client.send(
                asTeacher(teacher).POST(HttpRequest.BodyPublishers.ofByteArray(body)).build(),
                HttpResponse.BodyHandlers.ofString());

        assertThat(response.statusCode()).isEqualTo(202);
        assertThat(countJobs(teacher)).isEqualTo(1);
    }

    private void assertPayloadTooLarge(final HttpResponse<String> response) throws Exception {
        assertThat(response.statusCode()).isEqualTo(413);
        final JsonNode problem = objectMapper.readTree(response.body());
        assertThat(problem.get("code").asText()).isEqualTo("PAYLOAD_TOO_LARGE");
        assertThat(problem.get("params").get("max").asLong()).isEqualTo(1_048_576L);
    }

    private HttpRequest.Builder asTeacher(final String teacherId) {
        return HttpRequest.newBuilder(URI.create("http://localhost:" + port + ENDPOINT))
                .timeout(Duration.ofSeconds(10))
                .header("Content-Type", "application/json")
                .header("X-Principal-Type", "user")
                .header("X-User-Id", teacherId)
                .header("X-Organization-Id", TestOrganizationIds.ORGANIZATION_ID.toString())
                .header("X-User-Roles", "PROFESSOR");
    }

    private byte[] body(final String gradingConfig) throws Exception {
        return objectMapper.writeValueAsString(Map.of(
                "grading_config", gradingConfig,
                "source", Map.of("repo", "docente/solucion", "sha", SHA_40),
                "tests", Map.of("repo", "docente/tests", "sha", SHA_40, "path", "challenges/ej1")))
                .getBytes(StandardCharsets.UTF_8);
    }

    private static String newTeacher() {
        return UUID.randomUUID().toString();
    }

    private long countJobs(final String teacherId) {
        final Long total = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM grading_job WHERE requested_by = ?", Long.class, teacherId);
        return total == null ? 0 : total;
    }
}
