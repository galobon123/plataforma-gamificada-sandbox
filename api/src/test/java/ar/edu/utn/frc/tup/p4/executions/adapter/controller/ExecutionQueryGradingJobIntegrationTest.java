package ar.edu.utn.frc.tup.p4.executions.adapter.controller;

import ar.edu.utn.frc.tup.p4.TestOrganizationIds;

import ar.edu.utn.frc.tup.p4.AbstractPostgresMigrationTest;
import ar.edu.utn.frc.tup.p4.executions.adapter.persistence.ExecutionEntity;
import ar.edu.utn.frc.tup.p4.executions.adapter.persistence.SpringDataExecutionRepository;
import ar.edu.utn.frc.tup.p4.executions.domain.Execution;
import ar.edu.utn.frc.tup.p4.executions.domain.ExecutionStatus;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import ar.edu.utn.frc.tup.p4.security.TestServiceIdentity;
import org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.sql.SQLException;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * HU-2.1-T4 contra PostgreSQL real (Testcontainers): el GET
 * /api/sandbox/executions/{id} del camino nuevo lee de grading_job y
 * traduce el estado interno a la vista pública de E7 (PENDING y DISPATCHED
 * como QUEUED, RUNNING igual, INFRA_FAILED y TIMED_OUT como INTERNAL_ERROR,
 * COMPLETED según el status del agente) sin exponer result, score ni suites
 * hasta HU-7.1-T4. El índice único de execution_id es el que garantiza la
 * cardinalidad "un execution_id <-> un job_id".
 *
 * <p>Mismo arranque que {@link ExecutionQueryHu04IntegrationTest}: Flyway a
 * mano porque spring-boot-autoconfigure no trae su autoconfiguración, y
 * MockMvc con identidad de servicio porque el endpoint exige autenticación
 * (HU-03 CA5).</p>
 */
@SpringBootTest
@ActiveProfiles("test")
@DirtiesContext
class ExecutionQueryGradingJobIntegrationTest extends AbstractPostgresMigrationTest {

    /** Any 40-hex sha; the input validators live in HU-1.1, not here. */
    private static final String SHA = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa";

    /** SQLSTATE of a unique violation (PostgreSQL, V13 unique index). */
    private static final String UNIQUE_VIOLATION = "23505";

    @Autowired
    private WebApplicationContext webApplicationContext;

    @Autowired
    private SpringDataExecutionRepository springDataRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private MockMvc mockMvc;

    @DynamicPropertySource
    static void datasourceProperties(final DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
        registry.add("spring.datasource.driverClassName", () -> "org.postgresql.Driver");
        registry.add("spring.jpa.database-platform", () -> "org.hibernate.dialect.PostgreSQLDialect");
        registry.add("spring.jpa.hibernate.ddl-auto", () -> "validate");
    }

    @BeforeEach
    void setUpMockMvc() {
        this.mockMvc = MockMvcBuilders.webAppContextSetup(this.webApplicationContext)
                .apply(SecurityMockMvcConfigurers.springSecurity())
                .defaultRequest(TestServiceIdentity.withServiceIdentity(get("/")))
                .build();
    }

    /**
     * El GET lee de grading_job aunque no exista fila en executions: el
     * camino nuevo nace PENDING y el público lo ve QUEUED, sin resultado.
     */
    @Test
    void getReturnsQueuedForAPendingJobWithoutAnExecutionRow() throws Exception {
        final UUID executionId = insertJob("PENDING", null);

        mockMvc.perform(get("/api/sandbox/executions/{id}", executionId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.execution_id").value(executionId.toString()))
                .andExpect(jsonPath("$.status").value("QUEUED"))
                .andExpect(jsonPath("$.result").doesNotExist());
    }

    /**
     * El job manda sobre la fila de executions: con el job en PENDING y
     * executions en RUNNING, la respuesta es QUEUED (si el GET leyera la
     * tabla vieja respondería RUNNING).
     */
    @Test
    void jobRowWinsOverAStaleExecutionRow() throws Exception {
        final ExecutionEntity execution = saveRunningExecution("submission-t4-stale:1");
        insertJob("PENDING", null, execution.getId());

        mockMvc.perform(get("/api/sandbox/executions/{id}", execution.getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("QUEUED"))
                .andExpect(jsonPath("$.result").doesNotExist());
    }

    /**
     * RUNNING se informa igual en los dos vocabularios (tabla E7).
     */
    @Test
    void getReturnsRunningForARunningJob() throws Exception {
        final UUID executionId = insertJob("RUNNING", null);

        mockMvc.perform(get("/api/sandbox/executions/{id}", executionId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("RUNNING"))
                .andExpect(jsonPath("$.result").doesNotExist());
    }

    /**
     * HU-2.4-T4: los terminales de infraestructura INFRA_FAILED y
     * TIMED_OUT se informan INTERNAL_ERROR, sin resultado.
     */
    @Test
    void getMapsInfrastructureFailuresToInternalError() throws Exception {
        final UUID infraFailed = insertJob("INFRA_FAILED", null);
        mockMvc.perform(get("/api/sandbox/executions/{id}", infraFailed))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("INTERNAL_ERROR"))
                .andExpect(jsonPath("$.result").doesNotExist());

        final UUID timedOut = insertJob("TIMED_OUT", null);
        mockMvc.perform(get("/api/sandbox/executions/{id}", timedOut))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("INTERNAL_ERROR"))
                .andExpect(jsonPath("$.result").doesNotExist());
    }

    /**
     * COMPLETED se traduce según el status que informó el agente dentro de
     * result (tabla E7): COMPLETED y TIMEOUT se exponen tal cual.
     */
    @Test
    void completedTranslatesTheAgentReportedStatus() throws Exception {
        assertCompletedJobResponds("{\"status\":\"COMPLETED\"}", "COMPLETED");
        assertCompletedJobResponds("{\"status\":\"TIMEOUT\"}", "TIMEOUT");
    }

    /**
     * La falla del agente bajo un COMPLETED no se disfraza de éxito: OOM
     * es MEMORY_LIMIT, INFRA_ERROR es INTERNAL_ERROR y cualquier status
     * desconocido o ausente también cae en INTERNAL_ERROR (nunca un
     * COMPLETED falso).
     */
    @Test
    void completedWithAFailedAgentReportMapsToInternalError() throws Exception {
        assertCompletedJobResponds("{\"status\":\"OOM\"}", "MEMORY_LIMIT");
        assertCompletedJobResponds("{\"status\":\"INFRA_ERROR\"}", "INTERNAL_ERROR");
        assertCompletedJobResponds("{\"status\":\"WHAT\"}", "INTERNAL_ERROR");
        assertCompletedJobResponds("{}", "INTERNAL_ERROR");
        assertCompletedJobResponds(null, "INTERNAL_ERROR");
    }

    /**
     * Regresión del camino actual (HU-04): sin fila en grading_job el GET
     * sigue leyendo executions, con su resultado crudo cuando es terminal.
     */
    @Test
    void getFallsBackToExecutionsWhenNoJobExists() throws Exception {
        final ExecutionEntity execution = saveCompletedExecution("submission-t4-fallback:1");

        mockMvc.perform(get("/api/sandbox/executions/{id}", execution.getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("COMPLETED"))
                .andExpect(jsonPath("$.result.stdout").value("hello world"))
                .andExpect(jsonPath("$.result.exit_code").value(0))
                .andExpect(jsonPath("$.result.reports[0].name").value("report.txt"))
                .andExpect(jsonPath("$.score").doesNotExist())
                .andExpect(jsonPath("$.suites").doesNotExist())
                .andExpect(jsonPath("$.tests").doesNotExist());
    }

    /**
     * HU-2.1-T4: "un execution_id <-> un job_id". El índice único de V13
     * rechaza el segundo job de la misma ejecución con SQLSTATE 23505.
     */
    @Test
    void uniqueExecutionIdRejectsASecondJob() {
        final UUID executionId = UUID.randomUUID();
        insertJob("PENDING", null, executionId);

        assertThatThrownBy(() -> insertJob("PENDING", null, executionId))
                .isInstanceOf(DataIntegrityViolationException.class)
                .satisfies(ex -> assertThat(sqlStateOf(ex)).isEqualTo(UNIQUE_VIOLATION));
    }

    /**
     * Resultado completo del agente (formato de HU-4.4) con un mensaje de aserción y la evidencia
     * metidos a propósito: el GET expone score, suites[] y tests[] en snake_case y nada más.
     */
    private static final String FULL_RESULT = """
            {"status":"COMPLETED","compilation":{"status":"OK"},
             "suites":[{"id":"basicos","status":"COMPLETED",
                        "discovered":[{"class_name":"ej4.BasicTest","method_name":"sumaPositivos"}]},
                       {"id":"bordes","status":"TIMEOUT",
                        "discovered":[{"class_name":"ej4.EdgeTest","method_name":"nullInput"}]}],
             "tests":[{"suite":"basicos","class_name":"ej4.BasicTest","method_name":"sumaPositivos",
                       "tags":[],"status":"PASSED"},
                      {"suite":"bordes","class_name":"ej4.EdgeTest","method_name":"nullInput",
                       "tags":["edge"],"status":"FAILED","message":"expected:<4> but was:<5>"}],
             "evidence":{"stdout":"secreto del profesor","stderr":"","truncated":false}}
            """;

    /** HU-7.1-T4: el camino nuevo devuelve el puntaje y el detalle por suite y por test. */
    @Test
    void completedJobExposesScoreSuitesAndTests() throws Exception {
        final UUID executionId = insertGradedJob(FULL_RESULT, "87.50", "100");

        mockMvc.perform(get("/api/sandbox/executions/{id}", executionId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("COMPLETED"))
                .andExpect(jsonPath("$.score.max").value(100))
                .andExpect(content().string(containsString("\"score\":{\"earned\":87.50,\"max\":100}")))
                .andExpect(jsonPath("$.suites.length()").value(2))
                .andExpect(jsonPath("$.suites[0].id").value("basicos"))
                .andExpect(jsonPath("$.suites[0].status").value("COMPLETED"))
                .andExpect(jsonPath("$.suites[1].status").value("TIMEOUT"))
                .andExpect(jsonPath("$.tests.length()").value(2))
                .andExpect(jsonPath("$.tests[0].suite").value("basicos"))
                .andExpect(jsonPath("$.tests[0].class_name").value("ej4.BasicTest"))
                .andExpect(jsonPath("$.tests[0].method_name").value("sumaPositivos"))
                .andExpect(jsonPath("$.tests[0].status").value("PASSED"))
                .andExpect(jsonPath("$.tests[1].tags[0]").value("edge"))
                .andExpect(jsonPath("$.tests[1].status").value("FAILED"))
                // Un mensaje de aserción puede revelar un test oculto: no sale aunque el agente lo mande.
                .andExpect(jsonPath("$.tests[1].message").doesNotExist())
                .andExpect(content().string(not(containsString("expected:<4>"))))
                // La evidencia es del profesor (HU-7.1-T6) y no viaja en este GET.
                .andExpect(jsonPath("$.evidence").doesNotExist())
                .andExpect(content().string(not(containsString("secreto del profesor"))))
                .andExpect(jsonPath("$.suites[0].discovered").doesNotExist())
                .andExpect(jsonPath("$.result").doesNotExist())
                // HU-7.1-T5: el job_id es interno.
                .andExpect(jsonPath("$.job_id").doesNotExist());
    }

    /** HU-8.4-T2: cada suite expone su nivel de visibilidad configurado. */
    @Test
    void completedJobExposesVisibilityPerSuite() throws Exception {
        final String config = """
                {"suites":[{"id":"basicos"},{"id":"bordes","visibility":"score"}]}
                """;
        final UUID executionId = insertGradedJob(FULL_RESULT, "87.50", "100", config);

        mockMvc.perform(get("/api/sandbox/executions/{id}", executionId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("COMPLETED"))
                .andExpect(jsonPath("$.suites.length()").value(2))
                .andExpect(jsonPath("$.suites[0].id").value("basicos"))
                .andExpect(jsonPath("$.suites[0].visibility").value("tests"))
                .andExpect(jsonPath("$.suites[1].id").value("bordes"))
                .andExpect(jsonPath("$.suites[1].visibility").value("score"))
                .andExpect(jsonPath("$.tests.length()").value(2));
    }

    @Test
    void jobWithoutGradingConfigDefaultsToTests() throws Exception {
        final UUID executionId = insertGradedJob(FULL_RESULT, "87.50", "100", null);

        mockMvc.perform(get("/api/sandbox/executions/{id}", executionId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.suites[0].visibility").value("tests"))
                .andExpect(jsonPath("$.suites[1].visibility").value("tests"));
    }

    @Test
    void unknownOrNonTextVisibilityDefaultsToTests() throws Exception {
        final String config = """
                {"suites":[{"id":"basicos","visibility":"unknown_mode"},
                          {"id":"bordes","visibility":123}]}
                """;
        final UUID executionId = insertGradedJob(FULL_RESULT, "87.50", "100", config);

        mockMvc.perform(get("/api/sandbox/executions/{id}", executionId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.suites[0].visibility").value("tests"))
                .andExpect(jsonPath("$.suites[1].visibility").value("tests"));
    }

    @Test
    void suiteMissingFromTheConfigDefaultsToTests() throws Exception {
        final String config = """
                {"suites":[{"id":"otra_suite","visibility":"score"}]}
                """;
        final UUID executionId = insertGradedJob(FULL_RESULT, "87.50", "100", config);

        mockMvc.perform(get("/api/sandbox/executions/{id}", executionId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.suites[0].visibility").value("tests"))
                .andExpect(jsonPath("$.suites[1].visibility").value("tests"));
    }

    /**
     * Issue 385: una suite que se cortó publica como NOT_RUN los tests que descubrió y nunca
     * corrieron, para que el alumno distinga "este test no existe" de "este test nunca corrió".
     */
    @Test
    void timedOutSuitePublishesTheDiscoveredTestsThatNeverRanAsNotRun() throws Exception {
        final String result = """
                {"status":"COMPLETED","compilation":{"status":"OK"},
                 "suites":[{"id":"bordes","status":"TIMEOUT","discovered":[
                   {"class_name":"ej4.EdgeTest","method_name":"nullInput"},
                   {"class_name":"ej4.EdgeTest","method_name":"emptyInput"}]}],
                 "tests":[{"suite":"bordes","class_name":"ej4.EdgeTest","method_name":"nullInput",
                           "tags":["edge"],"status":"PASSED"}]}
                """;
        final UUID executionId = insertGradedJob(result, "0.00", "50.00");

        mockMvc.perform(get("/api/sandbox/executions/{id}", executionId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tests.length()").value(2))
                .andExpect(jsonPath("$.tests[0].method_name").value("nullInput"))
                .andExpect(jsonPath("$.tests[0].status").value("PASSED"))
                .andExpect(jsonPath("$.tests[1].suite").value("bordes"))
                .andExpect(jsonPath("$.tests[1].class_name").value("ej4.EdgeTest"))
                .andExpect(jsonPath("$.tests[1].method_name").value("emptyInput"))
                .andExpect(jsonPath("$.tests[1].status").value("NOT_RUN"));
    }

    /** Issue 385: una corrida en la que corrieron todos los tests descubiertos no publica NOT_RUN. */
    @Test
    void completeRunPublishesNoNotRunTest() throws Exception {
        final String result = """
                {"status":"COMPLETED","compilation":{"status":"OK"},
                 "suites":[{"id":"basicos","status":"COMPLETED","discovered":[
                   {"class_name":"ej4.BasicTest","method_name":"sumaPositivos"}]}],
                 "tests":[{"suite":"basicos","class_name":"ej4.BasicTest","method_name":"sumaPositivos",
                           "tags":[],"status":"PASSED"}]}
                """;
        final UUID executionId = insertGradedJob(result, "50.00", "50.00");

        mockMvc.perform(get("/api/sandbox/executions/{id}", executionId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tests.length()").value(1))
                .andExpect(jsonPath("$.tests[0].status").value("PASSED"));
    }

    /** Issue 385: una suite oculta no revela los nombres de los tests que nunca corrieron. */
    @Test
    void hiddenSuiteDoesNotNameTheTestsThatNeverRan() throws Exception {
        final String config = """
                {"suites":[{"id":"bordes","visibility":"score"}]}
                """;
        final String result = """
                {"status":"COMPLETED","compilation":{"status":"OK"},
                 "suites":[{"id":"bordes","status":"TIMEOUT","discovered":[
                   {"class_name":"ej4.EdgeTest","method_name":"nullInput"},
                   {"class_name":"ej4.EdgeTest","method_name":"emptyInput"}]}],
                 "tests":[]}
                """;
        final UUID executionId = insertGradedJob(result, "0.00", "50.00", config);

        mockMvc.perform(get("/api/sandbox/executions/{id}", executionId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.suites[0].visibility").value("score"))
                .andExpect(jsonPath("$.tests").isEmpty());
    }

    /**
     * HU-8.4-T7: Cada suite de un job completado expone su score (earned y max)
     * y el conteo de tests (passed_tests y total_tests), permitiendo distinguir suites
     * aprobadas (passed_tests == total_tests) de suites con puntaje parcial.
     */
    @Test
    void completedJobExposesScoreAndTestCountsPerSuite() throws Exception {
        final String config = """
                {"schemaVersion":1,"profile":"java21-junit","suites":[
                  {"id":"basicos","name":"basicos","points":50,
                   "select":{"classes":["ej4.BasicTest"]},"scoring":"proportional","visibility":"tests"},
                  {"id":"bordes","name":"bordes","points":50,
                   "select":{"classes":["ej4.EdgeTest"]},"scoring":"proportional","visibility":"score"}
                ]}
                """;
        final String result = """
                {"status":"COMPLETED","compilation":{"status":"OK"},
                 "suites":[
                   {"id":"basicos","status":"COMPLETED","discovered":[
                     {"class_name":"ej4.BasicTest","method_name":"t1"},
                     {"class_name":"ej4.BasicTest","method_name":"t2"}]},
                   {"id":"bordes","status":"COMPLETED","discovered":[
                     {"class_name":"ej4.EdgeTest","method_name":"t3"},
                     {"class_name":"ej4.EdgeTest","method_name":"t4"}]}
                 ],
                 "tests":[
                   {"suite":"basicos","class_name":"ej4.BasicTest","method_name":"t1","tags":[],"status":"PASSED"},
                   {"suite":"basicos","class_name":"ej4.BasicTest","method_name":"t2","tags":[],"status":"PASSED"},
                   {"suite":"bordes","class_name":"ej4.EdgeTest","method_name":"t3","tags":[],"status":"PASSED"},
                   {"suite":"bordes","class_name":"ej4.EdgeTest","method_name":"t4","tags":[],"status":"FAILED"}
                 ]}
                """;
        final UUID executionId = insertGradedJob(result, "75.00", "100.00", config);

        mockMvc.perform(get("/api/sandbox/executions/{id}", executionId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("COMPLETED"))
                .andExpect(jsonPath("$.suites.length()").value(2))
                .andExpect(jsonPath("$.suites[0].id").value("basicos"))
                .andExpect(jsonPath("$.suites[0].status").value("COMPLETED"))
                .andExpect(jsonPath("$.suites[0].visibility").value("tests"))
                .andExpect(jsonPath("$.suites[0].score.earned").value(50.0))
                .andExpect(jsonPath("$.suites[0].score.max").value(50.0))
                .andExpect(jsonPath("$.suites[0].passed_tests").value(2))
                .andExpect(jsonPath("$.suites[0].total_tests").value(2))
                .andExpect(jsonPath("$.suites[1].id").value("bordes"))
                .andExpect(jsonPath("$.suites[1].status").value("COMPLETED"))
                .andExpect(jsonPath("$.suites[1].visibility").value("score"))
                .andExpect(jsonPath("$.suites[1].score.earned").value(25.0))
                .andExpect(jsonPath("$.suites[1].score.max").value(50.0))
                .andExpect(jsonPath("$.suites[1].passed_tests").value(1))
                .andExpect(jsonPath("$.suites[1].total_tests").value(2));
    }

    /**
     * Una suite sin tests evaluados informa 0/0 con puntaje 0: no es una suite aprobada
     * aunque passed_tests == total_tests (el consumidor exige total_tests &gt; 0).
     */
    @Test
    void emptySuiteIsReportedAsZeroOverZeroWithZeroPoints() throws Exception {
        final String config = """
                {"schemaVersion":1,"profile":"java21-junit","suites":[
                  {"id":"vacia","name":"vacia","points":100,
                   "select":{"classes":["ej4.MissingTest"]},"scoring":"all_or_nothing","visibility":"tests"}
                ]}
                """;
        final String result = """
                {"status":"COMPLETED","compilation":{"status":"OK"},
                 "suites":[{"id":"vacia","status":"COMPLETED","discovered":[]}],
                 "tests":[]}
                """;
        final UUID executionId = insertGradedJob(result, "0.00", "100.00", config);

        mockMvc.perform(get("/api/sandbox/executions/{id}", executionId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("COMPLETED"))
                .andExpect(jsonPath("$.suites[0].score.earned").value(0.0))
                .andExpect(jsonPath("$.suites[0].score.max").value(100.0))
                .andExpect(jsonPath("$.suites[0].passed_tests").value(0))
                .andExpect(jsonPath("$.suites[0].total_tests").value(0));
    }

    /** Un job que no terminó COMPLETED no expone el detalle por suite, ni los conteos. */
    @Test
    void timedOutJobExposesNoSuiteDetail() throws Exception {
        final String config = """
                {"schemaVersion":1,"profile":"java21-junit","suites":[
                  {"id":"basicos","name":"basicos","points":50,
                   "select":{"classes":["ej4.BasicTest"]},"scoring":"proportional","visibility":"tests"}
                ]}
                """;
        final String result = """
                {"status":"TIMEOUT","suites":[{"id":"basicos","status":"TIMEOUT"}],"tests":[]}
                """;
        final UUID executionId = insertGradedJob(result, "0.00", "50.00", config);

        mockMvc.perform(get("/api/sandbox/executions/{id}", executionId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("TIMEOUT"))
                .andExpect(jsonPath("$.suites").doesNotExist());
    }

    /** Un error de compilación es nota: COMPLETED, 0 puntos y ninguna suite corrida. */
    @Test
    void compilationErrorIsCompletedWithEmptyDetailAndZeroPoints() throws Exception {
        final UUID executionId = insertGradedJob(
                "{\"status\":\"COMPLETED\",\"compilation\":{\"status\":\"FAILED\"},\"suites\":[],\"tests\":[]}",
                "0", "100");

        mockMvc.perform(get("/api/sandbox/executions/{id}", executionId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("COMPLETED"))
                .andExpect(jsonPath("$.score.earned").value(0))
                .andExpect(jsonPath("$.suites").isEmpty())
                .andExpect(jsonPath("$.tests").isEmpty())
                .andExpect(content().string(containsString("\"compilation\":{\"status\":\"FAILED\"}")));
    }

    /** Issue 283: OK se publica aunque no haya suites ni tests, solo el estado. */
    @Test
    void compilationOkIsExposedWithEmptyDetail() throws Exception {
        final UUID executionId = insertGradedJob(
                "{\"status\":\"COMPLETED\",\"compilation\":{\"status\":\"OK\",\"messages\":[\"x\"]},"
                        + "\"suites\":[],\"tests\":[]}", "0", "100");

        mockMvc.perform(get("/api/sandbox/executions/{id}", executionId))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("\"compilation\":{\"status\":\"OK\"}")))
                .andExpect(jsonPath("$.compilation.messages").doesNotExist());
    }

    /** Issue 283: sin evidencia la clave no aparece (ni null). */
    @Test
    void compilationIsAbsentWithoutEvidence() throws Exception {
        final UUID noNode = insertGradedJob("{\"status\":\"COMPLETED\",\"suites\":[],\"tests\":[]}", "0", "100");
        final UUID unknown = insertGradedJob(
                "{\"status\":\"COMPLETED\",\"compilation\":{\"status\":\"WEIRD\"}}", "0", "100");
        final UUID pending = insertJob("PENDING", null);

        for (final UUID id : List.of(noNode, unknown, pending)) {
            mockMvc.perform(get("/api/sandbox/executions/{id}", id))
                    .andExpect(status().isOk())
                    .andExpect(content().string(not(containsString("compilation"))));
        }
    }

    /** Mientras HU-4.2 no guarde el puntaje, el detalle sale igual y score se omite. */
    @Test
    void completedJobWithoutAStoredScoreOmitsIt() throws Exception {
        final UUID executionId = insertGradedJob(FULL_RESULT, null, null);

        mockMvc.perform(get("/api/sandbox/executions/{id}", executionId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("COMPLETED"))
                .andExpect(jsonPath("$.score").doesNotExist())
                .andExpect(jsonPath("$.tests.length()").value(2));
    }

    /** Una falla de infraestructura del agente no tiene detalle ni puntaje: nunca una nota cero. */
    @Test
    void agentInfraErrorHasNoScoreNorDetail() throws Exception {
        final UUID executionId = insertGradedJob(
                "{\"status\":\"INFRA_ERROR\",\"cause\":{\"code\":\"SANDBOX_RESULT_TOO_LARGE\"}}", null, null);

        mockMvc.perform(get("/api/sandbox/executions/{id}", executionId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("INTERNAL_ERROR"))
                .andExpect(jsonPath("$.score").doesNotExist())
                .andExpect(jsonPath("$.suites").doesNotExist())
                .andExpect(jsonPath("$.tests").doesNotExist())
                .andExpect(jsonPath("$.compilation").doesNotExist());
    }

    /** Antes de que haya un resultado aceptado no hay nada que mostrar. */
    @Test
    void jobsInFlightHaveNoScoreNorDetail() throws Exception {
        for (final String state : List.of("PENDING", "DISPATCHED", "RUNNING", "INFRA_FAILED", "TIMED_OUT")) {
            final UUID executionId = insertJob(state, null);
            mockMvc.perform(get("/api/sandbox/executions/{id}", executionId))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.score").doesNotExist())
                    .andExpect(jsonPath("$.suites").doesNotExist())
                    .andExpect(jsonPath("$.tests").doesNotExist());
        }
    }

    /** Issue 388: verifies the complete database-to-HTTP metadata projection. */
    @Test
    void terminalJobExposesPersistedMetadata() throws Exception {
        final UUID id = insertJob("COMPLETED", "{\"status\":\"COMPLETED\"}");
        jdbcTemplate.update("UPDATE grading_job SET created_at = '2026-10-19T10:00:00Z', "
                + "claimed_at = '2026-10-19T10:00:10Z', completed_at = '2026-10-19T10:00:12.345Z' "
                + "WHERE execution_id = ?", id);
        mockMvc.perform(get("/api/sandbox/executions/{id}", id))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.created_at").value("2026-10-19T10:00:00Z"))
                .andExpect(jsonPath("$.completed_at").value("2026-10-19T10:00:12.345Z"))
                .andExpect(jsonPath("$.duration_ms").value(2345))
                .andExpect(jsonPath("$.attempt_id").value("attempt-" + id))
                .andExpect(jsonPath("$.source_sha").value(SHA))
                .andExpect(jsonPath("$.profile_id").value("java21-junit"))
                .andExpect(jsonPath("$.claimed_at").doesNotExist())
                .andExpect(jsonPath("$.dispatched_at").doesNotExist());
    }

    /** Issue 388: a failure before claim has identity but no invented duration. */
    @Test
    void infrastructureFailureWithoutClaimOmitsDuration() throws Exception {
        final UUID id = insertJob("INFRA_FAILED", null);
        jdbcTemplate.update("UPDATE grading_job SET completed_at = '2026-10-19T10:00:12Z' "
                + "WHERE execution_id = ?", id);
        mockMvc.perform(get("/api/sandbox/executions/{id}", id))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("INTERNAL_ERROR"))
                .andExpect(jsonPath("$.completed_at").value("2026-10-19T10:00:12Z"))
                .andExpect(jsonPath("$.attempt_id").value("attempt-" + id))
                .andExpect(jsonPath("$.duration_ms").doesNotExist());
    }

    /** Issue 388: queued/running responses retain their original shape. */
    @Test
    void inFlightJobsOmitAllMetadata() throws Exception {
        for (final String state : List.of("PENDING", "DISPATCHED", "RUNNING")) {
            final UUID id = insertJob(state, null);
            mockMvc.perform(get("/api/sandbox/executions/{id}", id))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.created_at").doesNotExist())
                    .andExpect(jsonPath("$.completed_at").doesNotExist())
                    .andExpect(jsonPath("$.duration_ms").doesNotExist())
                    .andExpect(jsonPath("$.attempt_id").doesNotExist())
                    .andExpect(jsonPath("$.source_sha").doesNotExist())
                    .andExpect(jsonPath("$.profile_id").doesNotExist());
        }
    }

    private UUID insertGradedJob(final String result, final String earned, final String max) {
        return insertGradedJob(result, earned, max, null);
    }

    private UUID insertGradedJob(final String result, final String earned, final String max,
                                 final String gradingConfig) {
        final UUID executionId = insertJob("COMPLETED", result);
        if (gradingConfig != null) {
            jdbcTemplate.update("UPDATE grading_job SET grading_config = ?::jsonb WHERE execution_id = ?::uuid",
                    gradingConfig, executionId);
        }
        jdbcTemplate.update("UPDATE grading_job SET score_earned = ?::numeric, score_max = ?::numeric "
                + "WHERE execution_id = ?::uuid", earned, max, executionId);
        return executionId;
    }

    private void assertCompletedJobResponds(final String agentReport, final String expected)
            throws Exception {
        final UUID executionId = insertJob("COMPLETED", agentReport);

        mockMvc.perform(get("/api/sandbox/executions/{id}", executionId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value(expected))
                .andExpect(jsonPath("$.result").doesNotExist());
    }

    private UUID insertJob(final String state, final String agentReport) {
        return insertJob(state, agentReport, UUID.randomUUID());
    }

    private UUID insertJob(final String state, final String agentReport, final UUID executionId) {
        jdbcTemplate.update(
                "INSERT INTO grading_job (organization_id, execution_id, attempt_id, source_repo, source_sha, "
                        + "tests_repo, tests_sha, tests_path, profile_id, state, result, pipeline_target_id) "
                        + "VALUES ('11111111-1111-4111-8111-111111111111', ?::uuid, ?, 'owner/app', ?, 'owner/tests', ?, 'ej1', "
                        + "'java21-junit', ?, ?::jsonb, 1)",
                executionId, "attempt-" + executionId, SHA, SHA, state, agentReport);
        return executionId;
    }

    private ExecutionEntity saveRunningExecution(final String idempotencyKey) {
        final ExecutionEntity entity = newExecution(idempotencyKey);
        entity.setStatus(ExecutionStatus.RUNNING.name());
        return springDataRepository.save(entity);
    }

    private ExecutionEntity saveCompletedExecution(final String idempotencyKey) {
        final ExecutionEntity entity = newExecution(idempotencyKey);
        entity.setStatus(ExecutionStatus.COMPLETED.name());
        entity.setStdout("hello world");
        entity.setStderr("warning: unused import");
        entity.setReports("[{\"name\":\"report.txt\",\"content\":\"aGVsbG8=\"}]");
        entity.setToolExitCode(0);
        return springDataRepository.save(entity);
    }

    private ExecutionEntity newExecution(final String idempotencyKey) {
        final Execution execution = Execution.createForSource(
                idempotencyKey,
                "java21-junit",
                "student-1",
                "course-1",
                TestOrganizationIds.ORGANIZATION_ID,
                "fingerprint"
        );
        return ExecutionEntity.fromDomain(execution);
    }

    private static String sqlStateOf(final Throwable ex) {
        Throwable current = ex;
        while (current != null) {
            if (current instanceof SQLException sqlEx) {
                return sqlEx.getSQLState();
            }
            current = current.getCause();
        }
        return null;
    }
}
