package ar.edu.utn.frc.tup.p4.executions.adapter.controller;

import ar.edu.utn.frc.tup.p4.TestOrganizationIds;
import ar.edu.utn.frc.tup.p4.AbstractPostgresTest;
import ar.edu.utn.frc.tup.p4.security.TestServiceIdentity;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.util.UUID;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Issue #569 against real PostgreSQL: {@code GET /executions/{id}/evidence} gives the teacher the
 * {@code evidence} the agent delivered and the job stored, and nobody else.
 */
@SpringBootTest
class ExecutionEvidenceIntegrationTest extends AbstractPostgresTest {

    private static final String SHA = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa";
    private static final String EVIDENCE_URL = "/api/sandbox/executions/{id}/evidence";
    private static final String CODE = "$.code";
    private static final String NOT_FOUND = "SANDBOX_EXECUTION_NOT_FOUND";
    private static final String USER_TYPE = "X-Principal-Type";
    private static final String USER_ID = "X-User-Id";
    private static final String ORGANIZATION = "X-Organization-Id";
    private static final String USER_ROLES = "X-User-Roles";
    private static final String RESULT_WITH_EVIDENCE = "{\"status\":\"COMPLETED\",\"suites\":[],\"tests\":[],"
            + "\"evidence\":{\"stdout\":\"expected:<4> but was:<5>\",\"stderr\":\"boom\\nstack\",\"truncated\":true}}";
    private static final String RESULT_WITHOUT_EVIDENCE = "{\"status\":\"COMPLETED\",\"suites\":[],\"tests\":[]}";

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

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        jdbcTemplate.update("DELETE FROM execution_regrade");
        jdbcTemplate.update("DELETE FROM outbox_messages");
        jdbcTemplate.update("DELETE FROM grading_job");
        jdbcTemplate.update("DELETE FROM executions");
        mockMvc = MockMvcBuilders.webAppContextSetup(webApplicationContext)
                .apply(SecurityMockMvcConfigurers.springSecurity())
                .build();
    }

    @Test
    @DisplayName("a teacher gets 200 with the complete stdout, stderr and truncated flag")
    void teacherReadsTheEvidence() throws Exception {
        final UUID execution = insertJob("COMPLETED", false, RESULT_WITH_EVIDENCE);

        mockMvc.perform(asTeacher(get(EVIDENCE_URL, execution)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.stdout").value("expected:<4> but was:<5>"))
                .andExpect(jsonPath("$.stderr").value("boom\nstack"))
                .andExpect(jsonPath("$.truncated").value(true));
    }

    @Test
    @DisplayName("an admin reads the evidence too")
    void adminReadsTheEvidence() throws Exception {
        final UUID execution = insertJob("COMPLETED", false, RESULT_WITH_EVIDENCE);

        mockMvc.perform(get(EVIDENCE_URL, execution).header(USER_TYPE, "user").header(ORGANIZATION, TestOrganizationIds.ORGANIZATION_ID.toString())
                        .header(USER_ID, "11111111-1111-4111-8111-111111111118").header(USER_ROLES, "ADMIN"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.truncated").value(true));
    }

    @Test
    @DisplayName("a service with MS and the executions scope reads the evidence")
    void serviceWithExecutionScopeReadsTheEvidence() throws Exception {
        final UUID execution = insertJob("COMPLETED", false, RESULT_WITH_EVIDENCE);

        mockMvc.perform(TestServiceIdentity.withServiceIdentity(get(EVIDENCE_URL, execution)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.truncated").value(true));
    }

    @Test
    @DisplayName("a service without the executions scope cannot read the evidence, even with a ROLE_ADMIN scope")
    void serviceWithoutExecutionScopeIsForbidden() throws Exception {
        final UUID execution = insertJob("COMPLETED", false, RESULT_WITH_EVIDENCE);

        mockMvc.perform(get(EVIDENCE_URL, execution)
                        .header("X-Principal-Type", "service")
                        .header(ORGANIZATION, TestOrganizationIds.ORGANIZATION_ID.toString())
                        .header("X-Service-Id", "worker-1")
                        .header("X-Service-Scopes", "MS,ROLE_ADMIN"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.stdout").doesNotExist());
    }

    @Test
    @DisplayName("the response carries only stdout, stderr and truncated")
    void responseHasOnlyTheThreeFields() throws Exception {
        final UUID execution = insertJob("COMPLETED", false, RESULT_WITH_EVIDENCE);

        mockMvc.perform(asTeacher(get(EVIDENCE_URL, execution)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(3))
                .andExpect(jsonPath("$.status").doesNotExist())
                .andExpect(jsonPath("$.suites").doesNotExist());
    }

    @Test
    @DisplayName("a student and an anonymous caller are rejected")
    void studentAndAnonymousCallersAreRejected() throws Exception {
        final UUID execution = insertJob("COMPLETED", false, RESULT_WITH_EVIDENCE);

        mockMvc.perform(get(EVIDENCE_URL, execution).header(USER_TYPE, "user").header(ORGANIZATION, TestOrganizationIds.ORGANIZATION_ID.toString())
                        .header(USER_ID, "11111111-1111-4111-8111-111111111119").header(USER_ROLES, "STUDENT"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.stdout").doesNotExist());
        mockMvc.perform(get(EVIDENCE_URL, execution)).andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("a damaged tool_snapshot never breaks the evidence read (CR2-1)")
    void damagedSnapshotStillServesTheEvidence() throws Exception {
        final UUID execution = insertJob("COMPLETED", false, RESULT_WITH_EVIDENCE);
        jdbcTemplate.update("UPDATE grading_job SET tool_snapshot = CAST('{\"image\":\"x\"}' AS jsonb) "
                + "WHERE execution_id = ?", execution);

        mockMvc.perform(asTeacher(get(EVIDENCE_URL, execution)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.truncated").value(true));
    }

    @Test
    @DisplayName("an unknown or malformed execution id is 404")
    void unknownExecutionIsNotFound() throws Exception {
        for (final String id : new String[] {UUID.randomUUID().toString(), "not-a-uuid"}) {
            mockMvc.perform(asTeacher(get(EVIDENCE_URL, id)))
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath(CODE).value(NOT_FOUND));
        }
    }

    @Test
    @DisplayName("an execution without a job (historical) is 404")
    void executionWithoutJobIsNotFound() throws Exception {
        final UUID execution = UUID.randomUUID();
        jdbcTemplate.update("INSERT INTO executions (organization_id, id, profile_id, student_id, course_id, idempotency_key, "
                + "status) VALUES ('11111111-1111-4111-8111-111111111111', ?, 'java21-junit', 'student-1', 'course-1', ?, 'COMPLETED')",
                execution, "key-" + execution);

        mockMvc.perform(asTeacher(get(EVIDENCE_URL, execution)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath(CODE).value(NOT_FOUND));
    }

    @Test
    @DisplayName("a job that has not delivered a result yet, or one without evidence, is 404")
    void jobWithoutEvidenceIsNotFound() throws Exception {
        final UUID pending = insertJob("PENDING", false, null);
        final UUID withoutEvidence = insertJob("COMPLETED", false, RESULT_WITHOUT_EVIDENCE);

        for (final UUID execution : new UUID[] {pending, withoutEvidence}) {
            mockMvc.perform(asTeacher(get(EVIDENCE_URL, execution)))
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath(CODE).value(NOT_FOUND));
        }
    }

    @Test
    @DisplayName("a dry-run is not served here: 404")
    void dryRunIsNotFound() throws Exception {
        final UUID dryRun = insertJob("COMPLETED", true, RESULT_WITH_EVIDENCE);

        mockMvc.perform(asTeacher(get(EVIDENCE_URL, dryRun)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath(CODE).value(NOT_FOUND));
    }

    @Test
    @DisplayName("the evidence of another organization's execution answers the same 404 as a missing one")
    void evidenceOfAnotherOrganizationIsHidden() throws Exception {
        final UUID execution = insertJob("COMPLETED", false, RESULT_WITH_EVIDENCE);
        jdbcTemplate.update("UPDATE grading_job SET organization_id = ? WHERE execution_id = ?",
                UUID.fromString("22222222-2222-4222-8222-222222222222"), execution);

        mockMvc.perform(asTeacher(get(EVIDENCE_URL, execution)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath(CODE).value(NOT_FOUND));
    }

    private static MockHttpServletRequestBuilder asTeacher(final MockHttpServletRequestBuilder builder) {
        return builder.header(USER_TYPE, "user").header(ORGANIZATION, TestOrganizationIds.ORGANIZATION_ID.toString())
                .header(USER_ID, "11111111-1111-4111-8111-111111111120").header(USER_ROLES, "PROFESSOR");
    }

    private UUID insertJob(final String jobState, final boolean dryRun, final String result) {
        final UUID execution = UUID.randomUUID();
        jdbcTemplate.update("INSERT INTO executions (organization_id, id, profile_id, student_id, course_id, idempotency_key, "
                + "status) VALUES ('11111111-1111-4111-8111-111111111111', ?, 'java21-junit', 'student-1', 'course-1', ?, 'COMPLETED')",
                execution, "key-" + execution);
        // A dry-run row must carry its draft, the hash of it and who asked (same shape as the regrade test).
        final String dryRunColumns = dryRun ? ", draft_config, config_sha256, requested_by" : "";
        final String dryRunValues = dryRun ? ", 'x', 'abc', 'teacher-1'" : "";
        jdbcTemplate.update("INSERT INTO grading_job (organization_id, execution_id, attempt_id, source_repo, source_sha, "
                + "tests_repo, tests_sha, tests_path, profile_id, state, result, is_dry_run, pipeline_target_id"
                + dryRunColumns + ") VALUES ('11111111-1111-4111-8111-111111111111', ?, ?, 'owner/app', ?, 'owner/tests', ?, 'ej1', 'java21-junit', ?, "
                + "CAST(? AS jsonb), ?, 1" + dryRunValues + ")",
                execution, "attempt-569-" + execution, SHA, SHA, jobState, result, dryRun);
        return execution;
    }
}
