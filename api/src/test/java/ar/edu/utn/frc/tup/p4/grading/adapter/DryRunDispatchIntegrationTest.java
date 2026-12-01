package ar.edu.utn.frc.tup.p4.grading.adapter;

import ar.edu.utn.frc.tup.p4.TestOrganizationIds;

import ar.edu.utn.frc.tup.p4.AbstractPostgresTest;
import ar.edu.utn.frc.tup.p4.executions.domain.RepoRef;
import ar.edu.utn.frc.tup.p4.grading.domain.target.PipelineTargetKind;
import ar.edu.utn.frc.tup.p4.grading.domain.port.GitHubContentsClient;
import ar.edu.utn.frc.tup.p4.grading.domain.port.GradingPipeline;
import ar.edu.utn.frc.tup.p4.grading.usecase.TestTarballs;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Map;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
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
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * A dry-run goes from {@code POST /executions/dry-run} to DISPATCHED with its
 * draft as {@code grading_config}, even when the tests repository has no
 * {@code grading.yml} (HU-9.2-T4). GitHub and the CI are fakes; the
 * coordinator step, the claim and the writes are the real ones.
 */
@SpringBootTest
class DryRunDispatchIntegrationTest extends AbstractPostgresTest {

    private static final String ENDPOINT = "/api/sandbox/executions/dry-run";

    private static final String SHA_40 = "3f9a1c2e4b5d6f708192a3b4c5d6e7f809102132";

    /** A draft on a seeded profile (V21), without the optional image. */
    private static final String DRAFT = """
            schemaVersion: 1
            profile: java21-junit
            suites:
              - id: basicos
                name: "Casos basicos"
                points: 100
                select: { classes: ["ej4.BasicTest"] }
                scoring: proportional
            """;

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
        // The scheduler must not race the test: it only starts the cycle that runCycle() repeats by hand.
        registry.add("app.grading.coordinator.enabled", () -> "true");
        registry.add("app.grading.coordinator.fixed-delay-ms", () -> "3600000");
        // The real client is only built (no network): GitHubConfiguration owns GitHubProperties.
        registry.add("app.github.token", () -> "dummy");
    }

    /** Stands in for GitHub (tests tarball without grading.yml) and for the CI. */
    @TestConfiguration
    static class Fakes {

        @Bean
        @Primary
        GitHubContentsClient fakeContentsClient() {
            final byte[] tarball = TestTarballs.tarGz(Map.of(
                    "docente-tests-abc/challenges/ej1/GeneratedChallengeTests.java", "class GeneratedChallengeTests {}"));
            return (RepoRef ref) -> tarball;
        }

        @Bean
        GradingPipeline fakeJenkins() {
            return new FakeGradingPipeline(PipelineTargetKind.JENKINS);
        }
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
    private ObjectMapper objectMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private GradingCoordinator coordinator;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        this.mockMvc = MockMvcBuilders.webAppContextSetup(webApplicationContext)
                .apply(SecurityMockMvcConfigurers.springSecurity())
                .build();
    }

    /** The seeded default target is GitHub Actions; the fake CI of this test is Jenkins. */
    private void useAJenkinsDefaultTarget() {
        jdbcTemplate.update("UPDATE pipeline_target SET is_default = FALSE WHERE is_default");
        jdbcTemplate.update("INSERT INTO pipeline_target (name, kind, repo, workflow, ref, base_url, credential_ref, "
                + "active, is_default) VALUES ('Jenkins (test)', 'JENKINS', 'jenkins/grade', 'grade', 'main', "
                + "'http://jenkins.invalid', 'env:JENKINS_TOKEN', TRUE, TRUE)");
    }

    @Test
    void aDryRunIsDispatchedWithItsDraftEvenIfTheTestsRepoHasNoGradingYml() throws Exception {
        useAJenkinsDefaultTarget();
        final String teacher = UUID.randomUUID().toString();
        final long executionsBefore = count("SELECT COUNT(*) FROM executions");
        final long outboxBefore = count("SELECT COUNT(*) FROM outbox_messages");
        final MvcResult accepted = mockMvc.perform(post(ENDPOINT)
                        .header("X-Principal-Type", "user")
                        .header("X-User-Id", teacher)
                        .header("X-User-Roles", "PROFESSOR")
                        .header("X-Organization-Id", TestOrganizationIds.ORGANIZATION_ID.toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "grading_config", DRAFT,
                                "source", Map.of("repo", "docente/solucion", "sha", SHA_40),
                                "tests", Map.of("repo", "docente/tests", "sha", SHA_40,
                                        "path", "challenges/ej1")))))
                .andExpect(status().isAccepted())
                .andReturn();
        final String dryRunId = objectMapper.readTree(accepted.getResponse().getContentAsString())
                .get("dry_run_id").asText();

        coordinator.runCycle();

        final Map<String, Object> row = jdbcTemplate.queryForMap(
                "SELECT state, CAST(grading_config AS text) AS config, executor_kind "
                        + "FROM grading_job WHERE execution_id = ?::uuid", dryRunId);
        assertThat(row.get("state")).isEqualTo("DISPATCHED");
        assertThat(row.get("executor_kind")).isEqualTo("JENKINS");
        final JsonNode stored = objectMapper.readTree((String) row.get("config"));
        assertThat(stored).isEqualTo(objectMapper.valueToTree(
                new Yaml(new SafeConstructor(new LoaderOptions())).load(DRAFT)));
        assertThat(count("SELECT COUNT(*) FROM executions")).isEqualTo(executionsBefore);
        assertThat(count("SELECT COUNT(*) FROM outbox_messages")).isEqualTo(outboxBefore);
    }

    private long count(final String sql) {
        final Long total = jdbcTemplate.queryForObject(sql, Long.class);
        return total == null ? 0 : total;
    }
}
