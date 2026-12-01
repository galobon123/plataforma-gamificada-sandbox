package ar.edu.utn.frc.tup.p4.executions.adapter.controller;

import ar.edu.utn.frc.tup.p4.AbstractPostgresMigrationTest;
import ar.edu.utn.frc.tup.p4.executions.domain.ExecutionStatus;
import ar.edu.utn.frc.tup.p4.executions.domain.GradingJobState;
import ar.edu.utn.frc.tup.p4.executions.domain.PublicExecutionStatus;
import ar.edu.utn.frc.tup.p4.security.TestTeacherIdentity;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.is;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@ActiveProfiles("test")
@DirtiesContext
@SuppressWarnings("PMD.AvoidDuplicateLiterals")
class TeacherExecutionsIntegrationTest extends AbstractPostgresMigrationTest {

    private static final String ENDPOINT = "/api/sandbox/admin/executions";
    private static final String REPO = "utn-tpi/challenge-tests";
    private static final String PATH = "tp1/grading.yml";
    private static final String SHA = "a1b2c3d4e5f6a1b2c3d4e5f6a1b2c3d4e5f6a1b2";
    private static final Instant T0 = Instant.parse("2026-10-01T10:00:00Z");

    @Autowired
    private WebApplicationContext context;

    @Autowired
    private JdbcTemplate jdbc;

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
        this.mockMvc = MockMvcBuilders.webAppContextSetup(context)
                .apply(SecurityMockMvcConfigurers.springSecurity())
                .build();
        jdbc.execute("DELETE FROM grading_job");
    }

    private MockHttpServletRequestBuilder challenge() {
        return get(ENDPOINT).param("tests_repo", REPO).param("tests_path", PATH).accept(MediaType.APPLICATION_JSON);
    }

    private String body(final MockHttpServletRequestBuilder request) throws Exception {
        return mockMvc.perform(TestTeacherIdentity.withTeacherIdentity(request))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
    }

    private List<String> attempts(final MockHttpServletRequestBuilder request) throws Exception {
        return JsonPath.read(body(request), "$.items[*].attempt_id");
    }

    @Test
    void teacherAndAdminReadTheListButOtherRolesAndAnonymousDoNot() throws Exception {
        mockMvc.perform(TestTeacherIdentity.withTeacherIdentity(challenge())).andExpect(status().isOk());
        mockMvc.perform(TestTeacherIdentity.withUserRoles(challenge(), "ADMIN")).andExpect(status().isOk());
        mockMvc.perform(TestTeacherIdentity.withUserRoles(challenge(), "STUDENT"))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code", is("FORBIDDEN")));
        mockMvc.perform(challenge())
                .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code", is("UNAUTHENTICATED")));
    }

    @Test
    void validationFailuresAnswer400() throws Exception {
        mockMvc.perform(TestTeacherIdentity.withTeacherIdentity(get(ENDPOINT).param("tests_path", PATH)))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code", is("VALIDATION_ERROR")));
        mockMvc.perform(TestTeacherIdentity.withTeacherIdentity(challenge().param("from", "2026-10-02T00:00:00Z")
                        .param("to", "2026-10-01T00:00:00Z")))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code", is("VALIDATION_ERROR")));
        mockMvc.perform(TestTeacherIdentity.withTeacherIdentity(challenge().param("size", "101")))
                .andExpect(status().isBadRequest());
    }

    @Test
    void listsOnlyTheRealJobsOfTheRequestedChallenge() throws Exception {
        insert("att-ok", REPO, PATH, "COMPLETED", "COMPLETED", false, T0);
        insert("att-dry", REPO, PATH, "COMPLETED", "COMPLETED", true, T0.plusSeconds(1));
        insert("att-other-path", REPO, "tp2/grading.yml", "COMPLETED", "COMPLETED", false, T0.plusSeconds(2));
        insert("att-other-repo", "utn-tpi/other", PATH, "COMPLETED", "COMPLETED", false, T0.plusSeconds(3));

        assertThat(attempts(challenge())).containsExactly("att-ok");
    }

    @Test
    void leavesOutTheJobsOfAnotherOrganization() throws Exception {
        insert("att-own", REPO, PATH, "COMPLETED", "COMPLETED", false, T0);
        insert("att-foreign", REPO, PATH, "COMPLETED", "COMPLETED", false, T0.plusSeconds(1));
        jdbc.update("UPDATE grading_job SET organization_id = ? WHERE attempt_id = 'att-foreign'",
                UUID.fromString("22222222-2222-4222-8222-222222222222"));

        assertThat(attempts(challenge())).containsExactly("att-own");
    }

    @Test
    void pagesInNewestFirstOrderWithAStableTieBreak() throws Exception {
        insert("att-old", REPO, PATH, "COMPLETED", "COMPLETED", false, T0);
        insert("att-tie-a", REPO, PATH, "COMPLETED", "COMPLETED", false, T0.plusSeconds(10));
        insert("att-tie-b", REPO, PATH, "COMPLETED", "COMPLETED", false, T0.plusSeconds(10));
        insert("att-new", REPO, PATH, "COMPLETED", "COMPLETED", false, T0.plusSeconds(20));

        assertThat(attempts(challenge())).containsExactly("att-new", "att-tie-b", "att-tie-a", "att-old");
        assertThat(attempts(challenge().param("size", "3").param("page", "0")))
                .containsExactly("att-new", "att-tie-b", "att-tie-a");
        assertThat(attempts(challenge().param("size", "3").param("page", "1"))).containsExactly("att-old");
        mockMvc.perform(TestTeacherIdentity.withTeacherIdentity(challenge().param("size", "3").param("page", "9")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items", hasSize(0)))
                .andExpect(jsonPath("$.total_elements", is(4)))
                .andExpect(jsonPath("$.total_pages", is(2)));
    }

    @Test
    void filtersByAttemptAndByCreatedAtRange() throws Exception {
        insert("att-1", REPO, PATH, "COMPLETED", "COMPLETED", false, T0);
        insert("att-2", REPO, PATH, "COMPLETED", "COMPLETED", false, T0.plusSeconds(60));
        insert("att-3", REPO, PATH, "COMPLETED", "COMPLETED", false, T0.plusSeconds(120));

        assertThat(attempts(challenge().param("attempt_id", "att-2"))).containsExactly("att-2");
        assertThat(attempts(challenge().param("from", T0.plusSeconds(60).toString())))
                .containsExactly("att-3", "att-2");
        assertThat(attempts(challenge().param("to", T0.plusSeconds(60).toString()))).containsExactly("att-1");
        assertThat(attempts(challenge().param("from", T0.plusSeconds(30).toString())
                .param("to", T0.plusSeconds(90).toString()))).containsExactly("att-2");
    }

    @Test
    void filtersByPublicStatusAndFlagsTheRerunnableOnes() throws Exception {
        insert("att-q", REPO, PATH, "PENDING", null, false, T0);
        insert("att-infra", REPO, PATH, "INFRA_FAILED", null, false, T0.plusSeconds(1));
        insert("att-timeout", REPO, PATH, "COMPLETED", "TIMEOUT", false, T0.plusSeconds(2));

        final String body = body(challenge().param("status", "INTERNAL_ERROR"));
        assertThat((List<String>) JsonPath.read(body, "$.items[*].attempt_id")).containsExactly("att-infra");
        assertThat((List<Boolean>) JsonPath.read(body, "$.items[*].rerunnable")).containsExactly(true);
        assertThat((List<String>) JsonPath.read(body, "$.items[*].error_cause")).containsExactly("INFRA_FAILED");
        assertThat(attempts(challenge().param("status", "QUEUED"))).containsExactly("att-q");
        assertThat(attempts(challenge().param("status", "TIMEOUT"))).containsExactly("att-timeout");
    }

    @Test
    void theStatusFilterAgreesWithThePublicStatusTableForEveryState() throws Exception {
        final String[] agentStatuses = {null, "COMPLETED", "TIMEOUT", "OOM", "INFRA_ERROR"};
        final List<String> expected = new ArrayList<>();
        int i = 0;
        for (final GradingJobState state : GradingJobState.values()) {
            for (final String agent : agentStatuses) {
                if (agent != null && state != GradingJobState.COMPLETED) {
                    continue;
                }
                final String attempt = "att-" + i++;
                insert(attempt, REPO, PATH, state.name(), agent, false, T0.plusSeconds(i));
                expected.add(attempt + ":" + PublicExecutionStatus.of(state, agent));
            }
        }
        final List<String> actual = new ArrayList<>();
        for (final ExecutionStatus status : ExecutionStatus.values()) {
            for (final String attempt : attempts(challenge().param("status", status.name()))) {
                actual.add(attempt + ":" + status);
            }
        }
        assertThat(actual).containsExactlyInAnyOrderElementsOf(expected);
    }

    @Test
    void theRepositoryOfTheChallengeIsMatchedIgnoringCase() throws Exception {
        insert("att-case", REPO, PATH, "COMPLETED", "COMPLETED", false, T0);

        for (final String queried : new String[] {REPO, "UTN-TPI/CHALLENGE-TESTS", "Utn-Tpi/Challenge-Tests"}) {
            assertThat(attempts(get(ENDPOINT).param("tests_repo", queried).param("tests_path", PATH)
                    .accept(MediaType.APPLICATION_JSON))).containsExactly("att-case");
        }
    }

    @Test
    void exposesHowManyTimesAnExecutionWasRegraded() throws Exception {
        insert("att-regraded", REPO, PATH, "COMPLETED", "COMPLETED", false, T0.plusSeconds(60));
        insert("att-untouched", REPO, PATH, "COMPLETED", "COMPLETED", false, T0);
        jdbc.update("UPDATE grading_job SET regrade_count = 2 WHERE attempt_id = ?", "att-regraded");

        final String json = body(challenge());

        assertThat((List<Integer>) JsonPath.read(json, "$.items[?(@.attempt_id=='att-regraded')].regrade_count"))
                .containsExactly(2);
        assertThat((List<Integer>) JsonPath.read(json, "$.items[?(@.attempt_id=='att-untouched')].regrade_count"))
                .containsExactly(0);
    }

    private void insert(final String attemptId, final String testsRepo, final String testsPath, final String state,
                        final String agentStatus, final boolean dryRun, final Instant createdAt) {
        final String result = agentStatus == null ? null : "{\"status\":\"" + agentStatus + "\"}";
        final Timestamp completed = "PENDING".equals(state) ? null : Timestamp.from(createdAt.plusSeconds(5));
        jdbc.update("INSERT INTO grading_job (organization_id, execution_id, attempt_id, source_repo, source_sha, tests_repo, "
                        + "tests_sha, tests_path, profile_id, state, result, is_dry_run, draft_config, config_sha256, "
                        + "pipeline_target_id, created_at, completed_at) "
                        + "VALUES ('11111111-1111-4111-8111-111111111111', ?, ?, 'owner/repo', ?, ?, ?, ?, 'java21-junit', ?, ?::jsonb, ?, ?, ?, 1, ?, ?)",
                UUID.randomUUID(), attemptId, SHA, testsRepo, SHA, testsPath, state, result, dryRun,
                dryRun ? "{}" : null, dryRun ? "sha256" : null, Timestamp.from(createdAt), completed);
    }
}
