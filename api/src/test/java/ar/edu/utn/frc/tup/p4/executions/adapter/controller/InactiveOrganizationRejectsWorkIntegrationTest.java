package ar.edu.utn.frc.tup.p4.executions.adapter.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.p4.AbstractPostgresMigrationTest;
import ar.edu.utn.frc.tup.p4.TestOrganizationIds;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

/**
 * Work is only accepted for an organization that is ACTIVE in {@code organization_status}: a job for any other
 * organization would never be claimed and would stay PENDING forever, so the request is refused with 404 and
 * nothing is stored.
 */
@SpringBootTest
@ActiveProfiles("test")
class InactiveOrganizationRejectsWorkIntegrationTest extends AbstractPostgresMigrationTest {

    private static final String EXECUTIONS_ENDPOINT = "/api/sandbox/executions";

    private static final String DRY_RUN_ENDPOINT = "/api/sandbox/executions/dry-run";

    private static final String SHA_40 = "3f9a1c2e4b5d6f708192a3b4c5d6e7f809102132";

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
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(webApplicationContext)
                .apply(SecurityMockMvcConfigurers.springSecurity())
                .build();
    }

    @Test
    void anExecutionForAnOrganizationWithoutAStatusRowIsRefusedAndStoresNothing() throws Exception {
        final UUID unknown = UUID.randomUUID();

        mockMvc.perform(executionRequest(unknown, "s-unknown")).andExpect(status().isNotFound());

        assertNothingStored();
    }

    @Test
    void anExecutionForASuspendedOrganizationIsRefusedAndStoresNothing() throws Exception {
        final UUID suspended = organizationWithStatus("SUSPENDED");

        mockMvc.perform(executionRequest(suspended, "s-suspended")).andExpect(status().isNotFound());

        assertNothingStored();
    }

    @Test
    void anExecutionForAnActiveOrganizationIsStillAccepted() throws Exception {
        final UUID active = organizationWithStatus("ACTIVE");

        mockMvc.perform(executionRequest(active, "s-active")).andExpect(status().isAccepted());
        mockMvc.perform(executionRequest(TestOrganizationIds.ORGANIZATION_ID, "s-seeded"))
                .andExpect(status().isAccepted());
    }

    @Test
    void aDryRunForAnOrganizationWithoutAStatusRowIsRefusedAndStoresNothing() throws Exception {
        mockMvc.perform(dryRunRequest(UUID.randomUUID())).andExpect(status().isNotFound());

        assertNothingStored();
    }

    @Test
    void aDryRunForASuspendedOrganizationIsRefusedAndStoresNothing() throws Exception {
        mockMvc.perform(dryRunRequest(organizationWithStatus("SUSPENDED"))).andExpect(status().isNotFound());

        assertNothingStored();
    }

    @Test
    void aDryRunForAnActiveOrganizationIsStillAccepted() throws Exception {
        mockMvc.perform(dryRunRequest(TestOrganizationIds.ORGANIZATION_ID)).andExpect(status().isAccepted());
    }

    private UUID organizationWithStatus(final String status) {
        final UUID id = UUID.randomUUID();
        jdbcTemplate.update("INSERT INTO organization_status (organization_id, status) VALUES (?, ?)", id, status);
        return id;
    }

    private MockHttpServletRequestBuilder executionRequest(final UUID organizationId, final String studentId)
            throws Exception {
        final String body = objectMapper.writeValueAsString(Map.of(
                "profile_id", "java21-junit",
                "student_id", studentId,
                "course_id", "course-1",
                "attempt_id", "attempt-" + studentId,
                "source", Map.of("repo", "alumno/solucion", "sha", SHA_40),
                "tests", Map.of("repo", "docente/tests", "sha", SHA_40, "path", "challenges/ej2")));
        return post(EXECUTIONS_ENDPOINT)
                .header("X-Principal-Type", "service")
                .header("X-Service-Id", "test-service")
                .header("X-Service-Scopes", "MS,sandbox.executions.use")
                .header("X-Organization-Id", organizationId.toString())
                .header("Idempotency-Key", "inactive:" + studentId)
                .contentType(MediaType.APPLICATION_JSON)
                .content(body);
    }

    private MockHttpServletRequestBuilder dryRunRequest(final UUID organizationId) throws Exception {
        final String body = objectMapper.writeValueAsString(Map.of(
                "grading_config", VALID_CONFIG,
                "source", Map.of("repo", "docente/solucion", "sha", SHA_40),
                "tests", Map.of("repo", "docente/tests", "sha", SHA_40, "path", "challenges/ej1")));
        return post(DRY_RUN_ENDPOINT)
                .header("X-Principal-Type", "user")
                .header("X-User-Id", "11111111-1111-4111-8111-111111111122")
                .header("X-Organization-Id", organizationId.toString())
                .header("X-User-Roles", "PROFESSOR")
                .contentType(MediaType.APPLICATION_JSON)
                .content(body);
    }

    /** Only the requests answered 202 may leave rows: those of the ACTIVE tests share this database. */
    private void assertNothingStored() {
        assertThat(count("SELECT COUNT(*) FROM executions WHERE organization_id NOT IN "
                + "(SELECT organization_id FROM organization_status WHERE status = 'ACTIVE')")).isZero();
        assertThat(count("SELECT COUNT(*) FROM grading_job WHERE organization_id NOT IN "
                + "(SELECT organization_id FROM organization_status WHERE status = 'ACTIVE')")).isZero();
        assertThat(count("SELECT COUNT(*) FROM outbox_messages WHERE organization_id NOT IN "
                + "(SELECT organization_id FROM organization_status WHERE status = 'ACTIVE')")).isZero();
    }

    private long count(final String sql) {
        final Long total = jdbcTemplate.queryForObject(sql, Long.class);
        return total == null ? 0 : total;
    }
}
