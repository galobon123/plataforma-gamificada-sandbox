package ar.edu.utn.frc.tup.p4.executions.adapter.controller;

import ar.edu.utn.frc.tup.p4.AbstractPostgresMigrationTest;
import ar.edu.utn.frc.tup.p4.security.TestServiceIdentity;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.http.MediaType;
import org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.time.Instant;
import java.util.UUID;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** HTTP contract and persistence boundaries for issue #401, on migrated PostgreSQL. */
@SpringBootTest
@ActiveProfiles("test")
@DirtiesContext
@SuppressWarnings("PMD.AvoidDuplicateLiterals")
class ExecutionListIntegrationTest extends AbstractPostgresMigrationTest {

    private static final String PATH = "/api/sandbox/executions";
    private static final String CREATED = "2026-10-19T12:00:00Z";
    private static final String COMPLETED = "2026-10-19T12:00:30Z";

    @Autowired
    private WebApplicationContext context;

    @Autowired
    private JdbcTemplate jdbc;

    private MockMvc mvc;
    private String attempt;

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
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context)
                .apply(SecurityMockMvcConfigurers.springSecurity()).build();
        attempt = UUID.randomUUID().toString();
    }

    @Test
    void paginatesByCreationThenJobIdAndCountsOnlyNormalJobsOfTheAttempt() throws Exception {
        final UUID oldest = insert(attempt, "PENDING", null, "2026-10-18T12:00:00Z", false);
        final UUID firstTie = insert(attempt, "RUNNING", null, CREATED, false);
        final UUID lastTie = insert(attempt, "DISPATCHED", null, CREATED, false);
        insert(attempt, "PENDING", null, "2026-10-20T12:00:00Z", true);
        insert("other-" + attempt, "PENDING", null, "2026-10-20T12:00:00Z", false);

        mvc.perform(list().param("size", "2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.page").value(0))
                .andExpect(jsonPath("$.size").value(2))
                .andExpect(jsonPath("$.total_elements").value(3))
                .andExpect(jsonPath("$.total_pages").value(2))
                .andExpect(jsonPath("$.items.length()").value(2))
                .andExpect(jsonPath("$.items[0].execution_id").value(lastTie.toString()))
                .andExpect(jsonPath("$.items[1].execution_id").value(firstTie.toString()));
        mvc.perform(list().param("page", "1").param("size", "2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].execution_id").value(oldest.toString()))
                .andExpect(jsonPath("$.total_elements").value(3));
        mvc.perform(list().param("page", "2").param("size", "2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items").isEmpty())
                .andExpect(jsonPath("$.total_elements").value(3));
    }

    @Test
    void returnsEmptyDefaultPageForUnknownOrDryRunOnlyAttempt() throws Exception {
        mvc.perform(list()).andExpect(status().isOk())
                .andExpect(jsonPath("$.items").isEmpty())
                .andExpect(jsonPath("$.page").value(0))
                .andExpect(jsonPath("$.size").value(20))
                .andExpect(jsonPath("$.total_elements").value(0))
                .andExpect(jsonPath("$.total_pages").value(0));
        insert(attempt, "COMPLETED", "COMPLETED", CREATED, true);
        mvc.perform(list()).andExpect(status().isOk())
                .andExpect(jsonPath("$.items").isEmpty())
                .andExpect(jsonPath("$.total_elements").value(0));
    }

    @ParameterizedTest
    @CsvSource({"PENDING,,QUEUED", "DISPATCHED,,QUEUED", "RUNNING,,RUNNING",
            "INFRA_FAILED,,INTERNAL_ERROR", "TIMED_OUT,,INTERNAL_ERROR",
            "COMPLETED,COMPLETED,COMPLETED", "COMPLETED,TIMEOUT,TIMEOUT",
            "COMPLETED,OOM,MEMORY_LIMIT", "COMPLETED,INFRA_ERROR,INTERNAL_ERROR",
            "COMPLETED,,INTERNAL_ERROR"})
    void mapsPublicStatusesWithoutExposingInternalResult(final String state, final String agentStatus,
                                                         final String expected) throws Exception {
        insert(attempt, state, agentStatus, CREATED, false);
        mvc.perform(list()).andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].status").value(expected))
                .andExpect(jsonPath("$.items[0].created_at").value(CREATED))
                .andExpect(jsonPath("$.items[0].source_sha").isString())
                .andExpect(jsonPath("$.items[0].profile_id").value("java21-junit"))
                .andExpect(jsonPath("$.items[0].result").doesNotExist())
                .andExpect(jsonPath("$.items[0].grading_config").doesNotExist())
                .andExpect(jsonPath("$.items[0].suites").doesNotExist())
                .andExpect(jsonPath("$.items[0].job_id").doesNotExist());
    }

    @Test
    void returnsPersistedScoresAndCompletionDatesOnlyWhenAvailable() throws Exception {
        final UUID id = insert(attempt, "COMPLETED", "COMPLETED", CREATED, false);
        jdbc.update("UPDATE grading_job SET score_earned = 7.25, score_max = 10, "
                + "completed_at = ?::timestamptz WHERE execution_id = ?", COMPLETED, id);
        mvc.perform(list()).andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].score.earned").value(7.25))
                .andExpect(jsonPath("$.items[0].score.max").value(10))
                .andExpect(jsonPath("$.items[0].completed_at").value(COMPLETED));
        jdbc.update("UPDATE grading_job SET state = 'RUNNING', completed_at = NULL WHERE execution_id = ?", id);
        mvc.perform(list()).andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].score").doesNotExist())
                .andExpect(jsonPath("$.items[0].completed_at").doesNotExist());
    }

    @ParameterizedTest
    @CsvSource({"page,-1,VALIDATION_INVALID_VALUE", "size,0,VALIDATION_INVALID_VALUE",
            "size,101,VALIDATION_INVALID_VALUE", "page,nope,VALIDATION_INVALID_FORMAT",
            "size,nope,VALIDATION_INVALID_FORMAT", "attempt_id,' ',VALIDATION_REQUIRED",
            "page,2147483648,VALIDATION_INVALID_FORMAT"})
    void rejectsInvalidQueryParameters(final String parameter, final String value,
                                       final String expectedCode) throws Exception {
        final MockHttpServletRequestBuilder request = TestServiceIdentity.withServiceIdentity(get(PATH))
                .param("attempt_id", parameter.equals("attempt_id") ? value : attempt);
        if (!parameter.equals("attempt_id")) {
            request.param(parameter, value);
        }
        mvc.perform(request).andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.errors[0].field").value(parameter))
                .andExpect(jsonPath("$.errors[0].code").value(expectedCode));
    }

    @Test
    void requiresAttemptAndRejectsAttemptLongerThanTheStoredColumn() throws Exception {
        mvc.perform(TestServiceIdentity.withServiceIdentity(get(PATH)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.errors[0].field").value("attempt_id"))
                .andExpect(jsonPath("$.errors[0].code").value("VALIDATION_REQUIRED"));
        mvc.perform(TestServiceIdentity.withServiceIdentity(get(PATH)).param("attempt_id", "a".repeat(101)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].field").value("attempt_id"))
                .andExpect(jsonPath("$.errors[0].code").value("VALIDATION_TOO_LONG"));
    }

    @Test
    void acceptsBoundaryValuesAndUsesALongOffsetForLargePageNumbers() throws Exception {
        attempt = "a".repeat(100);
        insert(attempt, "PENDING", null, CREATED, false);
        mvc.perform(list().param("size", "100"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.size").value(100))
                .andExpect(jsonPath("$.items.length()").value(1));
        mvc.perform(list().param("size", "100").param("page", "2147483647"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.page").value(2147483647))
                .andExpect(jsonPath("$.items").isEmpty())
                .andExpect(jsonPath("$.total_elements").value(1));
    }

    @Test
    void enforcesTheSameServiceScopeAsGetById() throws Exception {
        mvc.perform(get(PATH).param("attempt_id", attempt)).andExpect(status().isUnauthorized());
        mvc.perform(get(PATH).param("attempt_id", attempt)
                        .header("X-Principal-Type", "service").header("X-Service-Id", "other")
                        .header("X-Service-Scopes", "MS"))
                .andExpect(status().isForbidden());
    }

    private MockHttpServletRequestBuilder list() {
        return TestServiceIdentity.withServiceIdentity(get(PATH)).param("attempt_id", attempt);
    }

    private UUID insert(final String attemptId, final String state, final String agentStatus,
                        final String createdAt, final boolean dryRun) {
        final UUID id = UUID.randomUUID();
        final String sha = UUID.randomUUID().toString().replace("-", "") + "12345678";
        final String result = agentStatus == null ? null : "{\"status\":\"" + agentStatus + "\"}";
        jdbc.update("INSERT INTO grading_job (organization_id, execution_id, attempt_id, source_repo, source_sha, "
                + "tests_repo, tests_sha, tests_path, profile_id, state, result, pipeline_target_id, "
                + "created_at, is_dry_run, draft_config, config_sha256) "
                + "VALUES ('11111111-1111-4111-8111-111111111111', ?, ?, 'owner/app', ?, 'owner/tests', ?, 'ej1', 'java21-junit', ?, "
                + "?::jsonb, 1, ?::timestamptz, ?, ?, ?)", id, attemptId, sha, sha, state, result,
                Instant.parse(createdAt).toString(), dryRun, dryRun ? "draft" : null,
                dryRun ? "a".repeat(64) : null);
        return id;
    }
}
