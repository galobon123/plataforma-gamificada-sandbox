package ar.edu.utn.frc.tup.p4.executions.adapter.controller;

import ar.edu.utn.frc.tup.p4.AbstractPostgresTest;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import ar.edu.utn.frc.tup.p4.security.TestServiceIdentity;
import org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * End-to-end integration tests for {@code POST /executions} (source form) with PostgreSQL.
 */
@SpringBootTest
class CreateExecutionIntegrationTest extends AbstractPostgresTest {

    private static final String ENDPOINT = "/api/sandbox/executions";

    /** SHA de 40 hexadecimales en minúscula (HU-1.1-T2). */
    private static final String SHA_40 = "3f9a1c2e4b5d6f708192a3b4c5d6e7f809102132";

    /**
     * Rondas del test concurrente de idempotencia por par. Con una sola ronda el scheduler
     * podia serializar los dos requests (primero termina antes de que arranque el segundo) y
     * el test pasaba sin lock; con N rondas en pares distintos, la ausencia del lock tarda
     * menos en exponerse via DuplicateKeyException del indice unico V17 (PR #213 review).
     */
    private static final int CONCURRENCY_ROUNDS = 8;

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

    @Autowired
    private WebApplicationContext webApplicationContext;

    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @BeforeEach
    void setUp() {
        this.mockMvc = MockMvcBuilders.webAppContextSetup(webApplicationContext)
                .apply(SecurityMockMvcConfigurers.springSecurity())
                .defaultRequest(TestServiceIdentity.withServiceIdentity(post("/")))
                .build();
    }

    /**
     * Step 1: Missing Idempotency-Key header returns 422.
     */
    @Test
    void respondsUnprocessableEntityWhenTheIdempotencyKeyHeaderIsMissing() throws Exception {
        final String studentId = "s-nokey-" + UUID.randomUUID().toString().substring(0, 8);
        final String body = validRequestBody(studentId);

        mockMvc.perform(post(ENDPOINT)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("SANDBOX_MISSING_IDEMPOTENCY_KEY"))
                .andExpect(jsonPath("$.params").isEmpty())
                .andExpect(jsonPath("$.errors").isEmpty())
                .andExpect(jsonPath("$.timestamp").isString());

        assertEquals(0, ExecutionCounts.countExecutionsForStudent(jdbcTemplate, studentId));
    }

    /**
     * Blank required field returns 400.
     */
    @Test
    void respondsBadRequestWhenARequiredFieldIsBlank() throws Exception {
        final String studentId = "s-blank-" + UUID.randomUUID().toString().substring(0, 8);
        final String body = validRequestBody(studentId).replace(
                "\"profile_id\":\"java21-junit\"", "\"profile_id\":\"\"");

        mockMvc.perform(post(ENDPOINT)
                        .header("Idempotency-Key", "sub-blank:1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.errors.length()").value(1))
                .andExpect(jsonPath("$.errors[0].field").value("profile_id"))
                .andExpect(jsonPath("$.errors[0].code").value("VALIDATION_REQUIRED"))
                .andExpect(jsonPath("$.errors[0].params").isEmpty());
    }

    /**
     * Pins the failure mode of the snake_case wire: the api's own ObjectMapper
     * rejects unknown properties, so an old camelCase body is a 400, never
     * silently ignored.
     */
    @Test
    void respondsBadRequestWhenTheBodyUsesTheOldCamelCaseKeys() throws Exception {
        final String studentId = "s-camel-" + UUID.randomUUID().toString().substring(0, 8);
        final String body = "{"
                + "\"profileId\":\"java21-junit\","
                + "\"studentId\":\"" + studentId + "\","
                + "\"courseId\":\"course-1\","
                + "\"attemptId\":\"att-1\"}";

        mockMvc.perform(post(ENDPOINT)
                        .header("Idempotency-Key", "sub-camel:1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("BAD_REQUEST"))
                .andExpect(jsonPath("$.errors").isEmpty());

        assertEquals(0, ExecutionCounts.countExecutionsForStudent(jdbcTemplate, studentId));
    }

    /**
     * Discriminating twin of the test above: the body is otherwise fully valid
     * (it would be a 202), so only an unknown-property rejection can make it a
     * 400. It fails if the mapper ever ignores unknown keys.
     */
    @Test
    void respondsBadRequestWhenAValidBodyCarriesAnExtraOldCamelCaseKey() throws Exception {
        final String studentId = "s-extra-" + UUID.randomUUID().toString().substring(0, 8);
        final String body = validRequestBody(studentId).replaceFirst("^\\{", "{\"profileId\":\"x\",");

        mockMvc.perform(post(ENDPOINT)
                        .header("Idempotency-Key", "sub-extra:1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("BAD_REQUEST"));

        assertEquals(0, ExecutionCounts.countExecutionsForStudent(jdbcTemplate, studentId));
    }

    /**
     * HU-1.1 CA (D29): the new key in camelCase (attemptId) is an unknown
     * property and is rejected with 400, exactly like the old camelCase keys.
     */
    @Test
    void respondsBadRequestWhenTheBodyCarriesAttemptIdInCamelCase() throws Exception {
        final String studentId = "s-camatt-" + UUID.randomUUID().toString().substring(0, 8);
        final String body = validRequestBody(studentId).replaceFirst("^\\{", "{\"attemptId\":\"att-1\",");

        mockMvc.perform(post(ENDPOINT)
                        .header("Idempotency-Key", "sub-camatt:1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("BAD_REQUEST"));

        assertEquals(0, ExecutionCounts.countExecutionsForStudent(jdbcTemplate, studentId));
    }

    /**
     * Retiro del camino files[] (issue 205): la clave {@code files} ya no existe en el
     * modelo, así que el mapper (fail-on-unknown-properties) la rechaza con 400 aunque el
     * resto del body sea válido.
     */
    @Test
    void respondsBadRequestWhenTheBodyCarriesTheRetiredFilesKey() throws Exception {
        final String studentId = "s-both-" + UUID.randomUUID().toString().substring(0, 8);
        final String body = validRequestBody(studentId).replaceFirst("^\\{",
                "{\"files\":[{\"path\":\"Solution.java\",\"role\":\"solution\",\"content\":\"" + b64("class A {}")
                        + "\"}],");

        mockMvc.perform(post(ENDPOINT)
                        .header("Idempotency-Key", "sub-both-" + UUID.randomUUID().toString().substring(0, 8) + ":1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("BAD_REQUEST"));

        assertEquals(0, ExecutionCounts.countExecutionsForStudent(jdbcTemplate, studentId));
    }

    /**
     * HU-1.1-T2 CA: sin source se rechaza con 400 (source is required).
     */
    @Test
    void respondsBadRequestWhenTheBodyCarriesNoSource() throws Exception {
        final String studentId = "s-none-" + UUID.randomUUID().toString().substring(0, 8);
        final String body = "{"
                + "\"profile_id\":\"java21-junit\","
                + "\"student_id\":\"" + studentId + "\","
                + "\"course_id\":\"course-1\","
                + "\"attempt_id\":\"att-1\"}";

        mockMvc.perform(post(ENDPOINT)
                        .header("Idempotency-Key", "sub-none-" + UUID.randomUUID().toString().substring(0, 8) + ":1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));

        assertEquals(0, ExecutionCounts.countExecutionsForStudent(jdbcTemplate, studentId));
    }

    /**
     * HU-1.1-T2: con source, tests is required.
     */
    @Test
    void respondsBadRequestWhenSourceComesWithoutTests() throws Exception {
        final String studentId = "s-notests-" + UUID.randomUUID().toString().substring(0, 8);
        final String body = "{"
                + "\"profile_id\":\"java21-junit\","
                + "\"student_id\":\"" + studentId + "\","
                + "\"course_id\":\"course-1\","
                + "\"attempt_id\":\"att-1\","
                + "\"source\":{\"repo\":\"tpi-org/alumno-1\",\"sha\":\"" + SHA_40 + "\"}}";

        mockMvc.perform(post(ENDPOINT)
                        .header("Idempotency-Key", "sub-notests-" + UUID.randomUUID().toString().substring(0, 8) + ":1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));

        assertEquals(0, ExecutionCounts.countExecutionsForStudent(jdbcTemplate, studentId));
    }

    /**
     * HU-1.1-T2 (alcance confirmado): el fingerprint de idempotencia (T4) y el
     * esquema V13 (attempt_id NOT NULL) exigen attempt_id junto a source.
     */
    @Test
    void respondsBadRequestWhenSourceComesWithoutAttemptId() throws Exception {
        final String studentId = "s-noatt-" + UUID.randomUUID().toString().substring(0, 8);
        final String body = "{"
                + "\"profile_id\":\"java21-junit\","
                + "\"student_id\":\"" + studentId + "\","
                + "\"course_id\":\"course-1\","
                + "\"source\":{\"repo\":\"tpi-org/alumno-1\",\"sha\":\"" + SHA_40 + "\"},"
                + "\"tests\":{\"repo\":\"tpi-org/private-tests\",\"sha\":\"" + SHA_40 + "\",\"path\":\"challenges/ej4\"}}";

        mockMvc.perform(post(ENDPOINT)
                        .header("Idempotency-Key", "sub-noatt-" + UUID.randomUUID().toString().substring(0, 8) + ":1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));

        assertEquals(0, ExecutionCounts.countExecutionsForStudent(jdbcTemplate, studentId));
    }

    /**
     * HU-1.1-T2 CA: un sha de 39 caracteres se rechaza con 400.
     */
    @Test
    void respondsBadRequestWhenSourceShaHas39Characters() throws Exception {
        final String studentId = "s-sha39-" + UUID.randomUUID().toString().substring(0, 8);
        final String sha39 = SHA_40.substring(0, 39);
        final String body = "{"
                + "\"profile_id\":\"java21-junit\","
                + "\"student_id\":\"" + studentId + "\","
                + "\"course_id\":\"course-1\","
                + "\"attempt_id\":\"att-1\","
                + "\"source\":{\"repo\":\"tpi-org/alumno-1\",\"sha\":\"" + sha39 + "\"},"
                + "\"tests\":{\"repo\":\"tpi-org/private-tests\",\"sha\":\"" + SHA_40 + "\",\"path\":\"challenges/ej4\"}}";

        mockMvc.perform(post(ENDPOINT)
                        .header("Idempotency-Key", "sub-sha39-" + UUID.randomUUID().toString().substring(0, 8) + ":1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.errors.length()").value(1))
                .andExpect(jsonPath("$.errors[0].field").value("source.sha"))
                .andExpect(jsonPath("$.errors[0].code").value("VALIDATION_INVALID_FORMAT"))
                .andExpect(jsonPath("$.errors[0].params").isEmpty());

        assertEquals(0, ExecutionCounts.countExecutionsForStudent(jdbcTemplate, studentId));
    }

    /**
     * HU-1.1-T2 CA: un sha con mayúsculas se rechaza con 400.
     */
    @Test
    void respondsBadRequestWhenSourceShaContainsUppercase() throws Exception {
        final String studentId = "s-shaup-" + UUID.randomUUID().toString().substring(0, 8);
        final String upper = SHA_40.toUpperCase();
        final String body = "{"
                + "\"profile_id\":\"java21-junit\","
                + "\"student_id\":\"" + studentId + "\","
                + "\"course_id\":\"course-1\","
                + "\"attempt_id\":\"att-1\","
                + "\"source\":{\"repo\":\"tpi-org/alumno-1\",\"sha\":\"" + upper + "\"},"
                + "\"tests\":{\"repo\":\"tpi-org/private-tests\",\"sha\":\"" + SHA_40 + "\",\"path\":\"challenges/ej4\"}}";

        mockMvc.perform(post(ENDPOINT)
                        .header("Idempotency-Key", "sub-shaup-" + UUID.randomUUID().toString().substring(0, 8) + ":1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));

        assertEquals(0, ExecutionCounts.countExecutionsForStudent(jdbcTemplate, studentId));
    }

    /**
     * HU-1.1-T2: repo sin esquema (formato owner/nombre).
     */
    @Test
    void respondsBadRequestWhenSourceRepoCarriesAScheme() throws Exception {
        final String studentId = "s-scheme-" + UUID.randomUUID().toString().substring(0, 8);
        final String body = "{"
                + "\"profile_id\":\"java21-junit\","
                + "\"student_id\":\"" + studentId + "\","
                + "\"course_id\":\"course-1\","
                + "\"attempt_id\":\"att-1\","
                + "\"source\":{\"repo\":\"https://github.com/tpi-org/alumno-1\",\"sha\":\"" + SHA_40 + "\"},"
                + "\"tests\":{\"repo\":\"tpi-org/private-tests\",\"sha\":\"" + SHA_40 + "\",\"path\":\"challenges/ej4\"}}";

        mockMvc.perform(post(ENDPOINT)
                        .header("Idempotency-Key", "sub-scheme-" + UUID.randomUUID().toString().substring(0, 8) + ":1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));

        assertEquals(0, ExecutionCounts.countExecutionsForStudent(jdbcTemplate, studentId));
    }

    /**
     * HU-1.1-T2: repo sin espacios.
     */
    @Test
    void respondsBadRequestWhenSourceRepoContainsSpaces() throws Exception {
        final String studentId = "s-spaces-" + UUID.randomUUID().toString().substring(0, 8);
        final String body = "{"
                + "\"profile_id\":\"java21-junit\","
                + "\"student_id\":\"" + studentId + "\","
                + "\"course_id\":\"course-1\","
                + "\"attempt_id\":\"att-1\","
                + "\"source\":{\"repo\":\"tpi-org/alumno 1\",\"sha\":\"" + SHA_40 + "\"},"
                + "\"tests\":{\"repo\":\"tpi-org/private-tests\",\"sha\":\"" + SHA_40 + "\",\"path\":\"challenges/ej4\"}}";

        mockMvc.perform(post(ENDPOINT)
                        .header("Idempotency-Key", "sub-spaces-" + UUID.randomUUID().toString().substring(0, 8) + ":1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));

        assertEquals(0, ExecutionCounts.countExecutionsForStudent(jdbcTemplate, studentId));
    }

    /**
     * HU-1.1-T2 CA: tests.path con .. se rechaza con 400.
     */
    @Test
    void respondsBadRequestWhenTestsPathContainsParentDirectory() throws Exception {
        final String studentId = "s-dotdot-" + UUID.randomUUID().toString().substring(0, 8);
        final String body = "{"
                + "\"profile_id\":\"java21-junit\","
                + "\"student_id\":\"" + studentId + "\","
                + "\"course_id\":\"course-1\","
                + "\"attempt_id\":\"att-1\","
                + "\"source\":{\"repo\":\"tpi-org/alumno-1\",\"sha\":\"" + SHA_40 + "\"},"
                + "\"tests\":{\"repo\":\"tpi-org/private-tests\",\"sha\":\"" + SHA_40 + "\",\"path\":\"challenges/../ej4\"}}";

        mockMvc.perform(post(ENDPOINT)
                        .header("Idempotency-Key", "sub-dotdot-" + UUID.randomUUID().toString().substring(0, 8) + ":1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));

        assertEquals(0, ExecutionCounts.countExecutionsForStudent(jdbcTemplate, studentId));
    }

    /**
     * HU-1.1-T2: tests.path es relativa, sin / inicial.
     */
    @Test
    void respondsBadRequestWhenTestsPathStartsWithSlash() throws Exception {
        final String studentId = "s-abs-" + UUID.randomUUID().toString().substring(0, 8);
        final String body = "{"
                + "\"profile_id\":\"java21-junit\","
                + "\"student_id\":\"" + studentId + "\","
                + "\"course_id\":\"course-1\","
                + "\"attempt_id\":\"att-1\","
                + "\"source\":{\"repo\":\"tpi-org/alumno-1\",\"sha\":\"" + SHA_40 + "\"},"
                + "\"tests\":{\"repo\":\"tpi-org/private-tests\",\"sha\":\"" + SHA_40 + "\",\"path\":\"/challenges/ej4\"}}";

        mockMvc.perform(post(ENDPOINT)
                        .header("Idempotency-Key", "sub-abs-" + UUID.randomUUID().toString().substring(0, 8) + ":1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));

        assertEquals(0, ExecutionCounts.countExecutionsForStudent(jdbcTemplate, studentId));
    }

    /**
     * HU-1.1-T2 (alcance confirmado): attempt_id se acota al varchar(100) del
     * esquema V13, para que un valor excesivo falle aquí con 400 y no en T3
     * con 500.
     */
    @Test
    void respondsBadRequestWhenAttemptIdExceedsTheStoredLimit() throws Exception {
        final String studentId = "s-attlen-" + UUID.randomUUID().toString().substring(0, 8);
        final String longAttemptId = "a".repeat(101);
        final String body = "{"
                + "\"profile_id\":\"java21-junit\","
                + "\"student_id\":\"" + studentId + "\","
                + "\"course_id\":\"course-1\","
                + "\"attempt_id\":\"" + longAttemptId + "\","
                + "\"source\":{\"repo\":\"tpi-org/alumno-1\",\"sha\":\"" + SHA_40 + "\"},"
                + "\"tests\":{\"repo\":\"tpi-org/private-tests\",\"sha\":\"" + SHA_40 + "\",\"path\":\"challenges/ej4\"}}";

        mockMvc.perform(post(ENDPOINT)
                        .header("Idempotency-Key", "sub-attlen-" + UUID.randomUUID().toString().substring(0, 8) + ":1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.errors.length()").value(1))
                .andExpect(jsonPath("$.errors[0].field").value("attempt_id"))
                .andExpect(jsonPath("$.errors[0].code").value("VALIDATION_TOO_LONG"))
                .andExpect(jsonPath("$.errors[0].params.max").value(100));

        assertEquals(0, ExecutionCounts.countExecutionsForStudent(jdbcTemplate, studentId));
    }

    /**
     * Issue #287: one {@code errors[]} entry per invalid field, sorted by its
     * JSON name. A blank sha also fails its pattern, and only "required" is
     * reported; the header and the body fields come in the same list.
     */
    @Test
    void reportsEveryInvalidFieldOnceWithItsJsonName() throws Exception {
        final String studentId = "s-many-" + UUID.randomUUID().toString().substring(0, 8);
        final String body = "{"
                + "\"profile_id\":\"java21-junit\","
                + "\"student_id\":\"" + "s".repeat(51) + "\","
                + "\"course_id\":\"course-1\","
                + "\"attempt_id\":\"att-1\","
                + "\"source\":{\"repo\":\"tpi-org/alumno-1\",\"sha\":\"\"},"
                + "\"tests\":{\"repo\":\"tpi-org/private-tests\",\"sha\":\"" + SHA_40 + "\",\"path\":\"challenges/ej4\"}}";

        mockMvc.perform(post(ENDPOINT)
                        .header("Idempotency-Key", "k".repeat(101))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.errors.length()").value(3))
                .andExpect(jsonPath("$.errors[0].field").value("Idempotency-Key"))
                .andExpect(jsonPath("$.errors[1].field").value("source.sha"))
                .andExpect(jsonPath("$.errors[1].code").value("VALIDATION_REQUIRED"))
                .andExpect(jsonPath("$.errors[2].field").value("student_id"))
                .andExpect(jsonPath("$.errors[2].code").value("VALIDATION_TOO_LONG"))
                .andExpect(jsonPath("$.errors[2].params.max").value(50));

        assertEquals(0, ExecutionCounts.countExecutionsForStudent(jdbcTemplate, studentId));
    }

    /**
     * Issue #214 (pt. 5): el header {@code Idempotency-Key} se acota al
     * varchar(100) del esquema V1, igual que attempt_id (V13); una clave
     * excesiva se rechaza con 400 en el controlador (Bean Validation del
     * parámetro) y no llega a ser un 500 de la base con un request válido.
     */
    @Test
    void respondsBadRequestWhenIdempotencyKeyHeaderExceedsTheStoredLimit() throws Exception {
        final String studentId = "s-keylen-" + UUID.randomUUID().toString().substring(0, 8);
        final String longKey = "k".repeat(101);
        final String body = validSourceRequestBody(studentId, "att-1");

        mockMvc.perform(post(ENDPOINT)
                        .header("Idempotency-Key", longKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.errors.length()").value(1))
                .andExpect(jsonPath("$.errors[0].field").value("Idempotency-Key"))
                .andExpect(jsonPath("$.errors[0].code").value("VALIDATION_TOO_LONG"))
                .andExpect(jsonPath("$.errors[0].params.max").value(100));

        assertEquals(0, ExecutionCounts.countExecutionsForStudent(jdbcTemplate, studentId));
    }

    /**
     * V13; el valor pasa el patrón owner/nombre pero excede el tope, así el
     * rechazo cae en @Size y no en el formato.
     */
    @Test
    void respondsBadRequestWhenSourceRepoExceedsTheStoredLimit() throws Exception {
        final String studentId = "s-replen-" + UUID.randomUUID().toString().substring(0, 8);
        final String longRepo = "o".repeat(101) + "/" + "n".repeat(100);
        final String body = "{"
                + "\"profile_id\":\"java21-junit\","
                + "\"student_id\":\"" + studentId + "\","
                + "\"course_id\":\"course-1\","
                + "\"attempt_id\":\"att-1\","
                + "\"source\":{\"repo\":\"" + longRepo + "\",\"sha\":\"" + SHA_40 + "\"},"
                + "\"tests\":{\"repo\":\"tpi-org/private-tests\",\"sha\":\"" + SHA_40 + "\",\"path\":\"challenges/ej4\"}}";

        mockMvc.perform(post(ENDPOINT)
                        .header("Idempotency-Key", "sub-replen-" + UUID.randomUUID().toString().substring(0, 8) + ":1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.errors.length()").value(1))
                .andExpect(jsonPath("$.errors[0].field").value("source.repo"))
                .andExpect(jsonPath("$.errors[0].code").value("VALIDATION_TOO_LONG"))
                .andExpect(jsonPath("$.errors[0].params.max").value(200));

        assertEquals(0, ExecutionCounts.countExecutionsForStudent(jdbcTemplate, studentId));
    }

    /**
     * Revisión del PR #175 (bloqueante 4): con source, attempt_id no puede
     * venir vacío — la clave de idempotencia (attempt_id + sha, HU-1.1-T4) no
     * admite blancos.
     */
    @Test
    void respondsBadRequestWhenSourceComesWithBlankAttemptId() throws Exception {
        final String studentId = "s-blankatt-" + UUID.randomUUID().toString().substring(0, 8);
        final String body = "{"
                + "\"profile_id\":\"java21-junit\","
                + "\"student_id\":\"" + studentId + "\","
                + "\"course_id\":\"course-1\","
                + "\"attempt_id\":\"\","
                + "\"source\":{\"repo\":\"tpi-org/alumno-1\",\"sha\":\"" + SHA_40 + "\"},"
                + "\"tests\":{\"repo\":\"tpi-org/private-tests\",\"sha\":\"" + SHA_40 + "\",\"path\":\"challenges/ej4\"}}";

        mockMvc.perform(post(ENDPOINT)
                        .header("Idempotency-Key", "sub-blankatt-" + UUID.randomUUID().toString().substring(0, 8) + ":1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));

        assertEquals(0, ExecutionCounts.countExecutionsForStudent(jdbcTemplate, studentId));
    }

    /**
     * Revisión del PR #175 (bloqueante 1): tests.path es una whitelist estricta
     * sin metacaracteres de shell — un punto y coma reelaboraría el comando si
     * este path llegara crudo al worker.
     */
    @Test
    void respondsBadRequestWhenTestsPathContainsASemicolon() throws Exception {
        final String studentId = "s-semi-" + UUID.randomUUID().toString().substring(0, 8);
        final String body = "{"
                + "\"profile_id\":\"java21-junit\","
                + "\"student_id\":\"" + studentId + "\","
                + "\"course_id\":\"course-1\","
                + "\"attempt_id\":\"att-1\","
                + "\"source\":{\"repo\":\"tpi-org/alumno-1\",\"sha\":\"" + SHA_40 + "\"},"
                + "\"tests\":{\"repo\":\"tpi-org/private-tests\",\"sha\":\"" + SHA_40 + "\",\"path\":\"challenges/ej4;ls\"}}";

        mockMvc.perform(post(ENDPOINT)
                        .header("Idempotency-Key", "sub-semi-" + UUID.randomUUID().toString().substring(0, 8) + ":1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));

        assertEquals(0, ExecutionCounts.countExecutionsForStudent(jdbcTemplate, studentId));
    }

    /**
     * Revisión del PR #175 (bloqueante 1): idem, el pipe también queda fuera de
     * la whitelist.
     */
    @Test
    void respondsBadRequestWhenTestsPathContainsAPipe() throws Exception {
        final String studentId = "s-pipe-" + UUID.randomUUID().toString().substring(0, 8);
        final String body = "{"
                + "\"profile_id\":\"java21-junit\","
                + "\"student_id\":\"" + studentId + "\","
                + "\"course_id\":\"course-1\","
                + "\"attempt_id\":\"att-1\","
                + "\"source\":{\"repo\":\"tpi-org/alumno-1\",\"sha\":\"" + SHA_40 + "\"},"
                + "\"tests\":{\"repo\":\"tpi-org/private-tests\",\"sha\":\"" + SHA_40 + "\",\"path\":\"challenges/ej4|echo\"}}";

        mockMvc.perform(post(ENDPOINT)
                        .header("Idempotency-Key", "sub-pipe-" + UUID.randomUUID().toString().substring(0, 8) + ":1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));

        assertEquals(0, ExecutionCounts.countExecutionsForStudent(jdbcTemplate, studentId));
    }

    /**
     * HU-1.1-T3: A valid source request returns 202 Accepted, creates an execution
     * in QUEUED state, and inserts a pending grading job in PENDING state.
     */
    @Test
    void respondsAcceptedAndInsertsQueuedExecutionAndPendingGradingJobWhenSourceIsValid() throws Exception {
        final String studentId = "s-src-" + UUID.randomUUID().toString().substring(0, 8);
        final String key = "sub-src-" + UUID.randomUUID().toString().substring(0, 8) + ":1";
        final String body = validSourceRequestBody(studentId, "att-1");

        final String response = mockMvc.perform(post(ENDPOINT)
                        .header("Idempotency-Key", key)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isAccepted())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.execution_id").exists())
                .andExpect(jsonPath("$.status").value("QUEUED"))
                .andExpect(jsonPath("$.queue_position").doesNotExist())
                .andReturn().getResponse().getContentAsString();

        final String executionId = objectMapper.readTree(response).get("execution_id").asText();

        assertEquals(1, countExecutions(executionId));
        assertEquals("QUEUED", getExecutionStatus(executionId));
        assertEquals(1, countGradingJobs(executionId));
        assertEquals("PENDING", getGradingJobState(executionId));
        assertEquals(0, countExecutionFiles(executionId));
    }

    /**
     * HU-1.1-T4: Replaying with same idempotency key and same source payload returns original execution.
     */
    @Test
    void replayingWithSameIdempotencyKeyAndSameSourcePayloadReturnsOriginalExecution() throws Exception {
        final String studentId = "s-srcrep-" + UUID.randomUUID().toString().substring(0, 8);
        final String key = "sub-srcrep-" + UUID.randomUUID().toString().substring(0, 8) + ":1";
        final String body = validSourceRequestBody(studentId, "att-rep");

        final String firstResponse = mockMvc.perform(post(ENDPOINT)
                        .header("Idempotency-Key", key)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.status").value("QUEUED"))
                .andExpect(jsonPath("$.queue_position").doesNotExist())
                .andReturn().getResponse().getContentAsString();

        final String originalExecutionId = objectMapper.readTree(firstResponse).get("execution_id").asText();

        final String secondResponse = mockMvc.perform(post(ENDPOINT)
                        .header("Idempotency-Key", key)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.execution_id").value(originalExecutionId))
                .andExpect(jsonPath("$.status").value("QUEUED"))
                .andExpect(jsonPath("$.queue_position").doesNotExist())
                .andReturn().getResponse().getContentAsString();

        final String replayedExecutionId = objectMapper.readTree(secondResponse).get("execution_id").asText();
        assertEquals(originalExecutionId, replayedExecutionId);
        assertEquals(1, countExecutions(originalExecutionId));
        assertEquals(1, countGradingJobs(originalExecutionId));
    }

    /**
     * HU-1.1-T4: Replaying with same idempotency key and different source payload returns 409 conflict.
     */
    @Test
    void replayingWithSameIdempotencyKeyAndDifferentSourcePayloadReturnsConflict() throws Exception {
        final String studentId = "s-srcconf-" + UUID.randomUUID().toString().substring(0, 8);
        final String key = "sub-srcconf-" + UUID.randomUUID().toString().substring(0, 8) + ":1";
        final String firstBody = validSourceRequestBody(studentId, "att-c1");
        final String secondBody = validSourceRequestBody(studentId, "att-c2");

        mockMvc.perform(post(ENDPOINT)
                        .header("Idempotency-Key", key)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(firstBody))
                .andExpect(status().isAccepted());

        mockMvc.perform(post(ENDPOINT)
                        .header("Idempotency-Key", key)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(secondBody))
                .andExpect(status().isConflict())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("SANDBOX_IDEMPOTENCY_CONFLICT"));
    }

    /**
     * HU-1.1-T4: Same attempt_id and source.sha with different Idempotency-Key returns existing execution.
     */
    @Test
    void replayingWithSameAttemptIdAndSourceShaWithDifferentIdempotencyKeyReturnsSameExecution() throws Exception {
        final String studentId = "s-srcpair-" + UUID.randomUUID().toString().substring(0, 8);
        final String attemptId = "att-pair-" + UUID.randomUUID().toString().substring(0, 8);
        final String body = validSourceRequestBody(studentId, attemptId);

        final String firstResponse = mockMvc.perform(post(ENDPOINT)
                        .header("Idempotency-Key", "key-first-" + UUID.randomUUID().toString().substring(0, 8))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isAccepted())
                .andReturn().getResponse().getContentAsString();

        final String firstExecutionId = objectMapper.readTree(firstResponse).get("execution_id").asText();

        final String secondResponse = mockMvc.perform(post(ENDPOINT)
                        .header("Idempotency-Key", "key-second-" + UUID.randomUUID().toString().substring(0, 8))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isAccepted())
                .andReturn().getResponse().getContentAsString();

        final String secondExecutionId = objectMapper.readTree(secondResponse).get("execution_id").asText();
        assertEquals(firstExecutionId, secondExecutionId);
        assertEquals(1, countExecutions(firstExecutionId));
        assertEquals(1, countGradingJobs(firstExecutionId));
    }

    /**
     * Issue #214 (pt. 3): el replay por par corre ANTES de la admisión. Con el
     * alumno en su tope (3 en vuelo), re-subir el MISMO par con una clave nueva
     * devuelve 202 con la ejecución original en vez de 429 (06-api.md §5
     * promete 202 "con cualquier clave"); los límites solo frenan pares nuevos.
     */
    @Test
    void replayingAnExistingPairWithANewKeyAtTheStudentLimitReturnsTheOriginalExecution() throws Exception {
        final String studentId = "s-pt3-" + UUID.randomUUID().toString().substring(0, 8);
        final String firstAttempt = "att-pt3-" + UUID.randomUUID().toString().substring(0, 8);
        final String firstBody = validSourceRequestBody(studentId, firstAttempt);

        final String firstResponse = mockMvc.perform(post(ENDPOINT)
                        .header("Idempotency-Key", "key-pt3-1-" + UUID.randomUUID().toString().substring(0, 8))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(firstBody))
                .andExpect(status().isAccepted())
                .andReturn().getResponse().getContentAsString();
        final String firstExecutionId = objectMapper.readTree(firstResponse).get("execution_id").asText();

        // Llena el tope (3 en vuelo) con dos pares distintos más, ambos QUEUED.
        for (int i = 2; i <= 3; i++) {
            mockMvc.perform(post(ENDPOINT)
                            .header("Idempotency-Key", "key-pt3-" + i + "-" + UUID.randomUUID().toString().substring(0, 8))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(validSourceRequestBody(studentId, "att-pt3-fill-" + i)))
                    .andExpect(status().isAccepted());
        }
        assertEquals(3, ExecutionCounts.countExecutionsForStudent(jdbcTemplate, studentId));

        // Re-subida del primer par con clave nueva: replay 202, no 429.
        mockMvc.perform(post(ENDPOINT)
                        .header("Idempotency-Key", "key-pt3-replay-" + UUID.randomUUID().toString().substring(0, 8))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(firstBody))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.execution_id").value(firstExecutionId))
                .andExpect(jsonPath("$.status").value("QUEUED"))
                .andExpect(jsonPath("$.queue_position").doesNotExist());

        assertEquals(3, ExecutionCounts.countExecutionsForStudent(jdbcTemplate, studentId));
        assertEquals(1, countGradingJobs(firstExecutionId));
    }

    /**
     * HU-1.1-T4: Concurrent requests with the same attempt_id + source.sha and different
     * Idempotency-Key correct the attempt once: same execution_id and a single pending job.
     *
     * <p>Se corren varias rondas, cada una con un par (attempt_id, sha) nuevo, para que el
     * test sea determinista: si el lock advisory no serializara el check-then-act, en alguna
     * ronda los dos requests llegarían al INSERT con el mismo par y el índice único V17
     * (uq_grading_job_source_pair) forzaria un DuplicateKeyException -> 500, fallando el
     * assert de 202 (PR #213 review, punto 2 de 0fdcc49).
     */
    @Test
    void concurrentRequestsWithSameAttemptIdAndSourceShaAndDifferentKeysCreateOneJob() throws Exception {
        final ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            for (int round = 0; round < CONCURRENCY_ROUNDS; round++) {
                final String studentId = "s-srcconc-" + round + "-" + UUID.randomUUID().toString().substring(0, 8);
                final String attemptId = "att-conc-" + round + "-" + UUID.randomUUID().toString().substring(0, 8);
                final String body = validSourceRequestBody(studentId, attemptId);

                final CyclicBarrier barrier = new CyclicBarrier(2);

                final Callable<String> task = () -> {
                    final String key = "sub-srcconc-" + UUID.randomUUID().toString().substring(0, 8);
                    barrier.await();
                    final MvcResult result = mockMvc.perform(post(ENDPOINT)
                                    .header("Idempotency-Key", key)
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content(body))
                            .andReturn();
                    assertEquals(202, result.getResponse().getStatus());
                    return objectMapper.readTree(result.getResponse().getContentAsString()).get("execution_id").asText();
                };

                final Future<String> future1 = executor.submit(task);
                final Future<String> future2 = executor.submit(task);

                final String executionId1 = future1.get(10, TimeUnit.SECONDS);
                final String executionId2 = future2.get(10, TimeUnit.SECONDS);

                assertNotNull(executionId1);
                assertEquals(executionId1, executionId2);
                assertEquals(1, countExecutions(executionId1));
                assertEquals(1, countGradingJobs(executionId1));
            }
        } finally {
            executor.shutdownNow();
        }
    }

    /**
     * HU-1.1-T3 review (PR #213): concurrent requests of the SAME student with
     * different attempt pairs (different Idempotency-Key) must respect the
     * per-student in-flight limit. The pair is different per request, so
     * neither the source-pair advisory lock nor the V17 unique index
     * serialize them: without the per-student advisory lock all six read the
     * same count (0) and all insert, leaving limit + in-flight executions —
     * each one costing a real GitHub Actions run. With the lock, the
     * check-then-insert is serialized per student and exactly three pass.
     */
    @Test
    void concurrentRequestsOfTheSameStudentRespectTheStudentLimit() throws Exception {
        final int requests = 6;
        final int limit = 3;
        final String studentId = "s-srclimit-" + UUID.randomUUID().toString().substring(0, 8);
        final ExecutorService executor = Executors.newFixedThreadPool(requests);
        final CyclicBarrier barrier = new CyclicBarrier(requests);
        final List<Future<Integer>> statuses = new ArrayList<>();
        try {
            for (int i = 0; i < requests; i++) {
                final String attemptId = "att-limit-" + i + "-" + UUID.randomUUID().toString().substring(0, 8);
                final String body = validSourceRequestBody(studentId, attemptId);
                statuses.add(executor.submit(() -> {
                    final String key = "sub-srclimit-" + UUID.randomUUID().toString().substring(0, 8);
                    barrier.await();
                    return mockMvc.perform(post(ENDPOINT)
                                    .header("Idempotency-Key", key)
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content(body))
                            .andReturn().getResponse().getStatus();
                }));
            }

            int accepted = 0;
            int rejected = 0;
            for (final Future<Integer> future : statuses) {
                final int status = future.get(10, TimeUnit.SECONDS);
                if (status == 202) {
                    accepted++;
                }
                if (status == 429) {
                    rejected++;
                }
            }

            assertEquals(limit, accepted,
                    "sin el lock por alumno los requests concurrentes del mismo alumno entran todos");
            assertEquals(requests - limit, rejected);
            assertEquals(limit, ExecutionCounts.countExecutionsForStudent(jdbcTemplate, studentId));
        } finally {
            executor.shutdownNow();
        }
    }

    private String validRequestBody(final String studentId) {
        return validSourceRequestBody(studentId, "att-1");
    }

    private String validSourceRequestBody(final String studentId, final String attemptId) {
        return "{"
                + "\"profile_id\":\"java21-junit\","
                + "\"student_id\":\"" + studentId + "\","
                + "\"course_id\":\"course-1\","
                + "\"attempt_id\":\"" + attemptId + "\","
                + "\"source\":{\"repo\":\"tpi-org/student-1\",\"sha\":\"" + SHA_40 + "\"},"
                + "\"tests\":{\"repo\":\"tpi-org/private-tests\",\"sha\":\"" + SHA_40 + "\",\"path\":\"challenges/ej1\"}"
                + "}";
    }

    private int countGradingJobs(final String executionId) {
        final Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM grading_job WHERE execution_id = CAST(? AS uuid)", Integer.class, executionId);
        return count == null ? 0 : count;
    }

    private String getGradingJobState(final String executionId) {
        return jdbcTemplate.queryForObject(
                "SELECT state FROM grading_job WHERE execution_id = CAST(? AS uuid)", String.class, executionId);
    }

    private String getExecutionStatus(final String executionId) {
        return jdbcTemplate.queryForObject(
                "SELECT status FROM executions WHERE id = CAST(? AS uuid)", String.class, executionId);
    }

    private static String b64(final String text) {
        return Base64.getEncoder().encodeToString(text.getBytes(StandardCharsets.UTF_8));
    }

    private int countExecutions(final String executionId) {
        final Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM executions WHERE id = CAST(? AS uuid)", Integer.class, executionId);
        return count == null ? 0 : count;
    }

    private int countExecutionsForIdempotencyKey(final String idempotencyKey) {
        final Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM executions WHERE idempotency_key = ?", Integer.class, idempotencyKey);
        return count == null ? 0 : count;
    }

    private int countExecutionFiles(final String executionId) {
        final Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM execution_files WHERE execution_id = CAST(? AS uuid)", Integer.class, executionId);
        return count == null ? 0 : count;
    }

    private int countOutboxMessages(final String aggregateId) {
        final Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM outbox_messages WHERE aggregate_id = CAST(? AS uuid)", Integer.class, aggregateId);
        return count == null ? 0 : count;
    }
}

