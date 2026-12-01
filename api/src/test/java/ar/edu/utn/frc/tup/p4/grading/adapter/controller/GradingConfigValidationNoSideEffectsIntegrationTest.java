package ar.edu.utn.frc.tup.p4.grading.adapter.controller;

import ar.edu.utn.frc.tup.p4.AbstractPostgresMigrationTest;
import ar.edu.utn.frc.tup.p4.security.TestTeacherIdentity;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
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
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * HU-8.3-T2 against real PostgreSQL: validating drafts, valid or not, adds no
 * row to the job, outbox, dispatch or execution tables. The profile comes from
 * the V21 catalog seed, as in production.
 */
@SpringBootTest
@ActiveProfiles("test")
class GradingConfigValidationNoSideEffectsIntegrationTest extends AbstractPostgresMigrationTest {

    private static final String PATH = "/api/sandbox/grading/config/validate";

    private static final List<String> TABLES =
            List.of("grading_job", "outbox_messages", "github_dispatches", "executions");

    private static final ObjectMapper JSON = new ObjectMapper();

    private static final String VALID = """
            schemaVersion: 1
            profile: java21-junit
            limits:
              timeoutSec: 60
              memoryMb: 512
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
                .build();
    }

    @Test
    void validatingValidAndInvalidDraftsWritesNoRow() throws Exception {
        final Map<String, Long> before = rowCounts();

        validate(VALID, 200);
        validate(VALID.replace("points: 100", "points: 0"), 422);
        validate(VALID.replace("profile: java21-junit", "profile: cobol-85"), 422);
        validate("schemaVersion: 1\nsuites: [unclosed", 422);
        validate(VALID, 200);

        assertThat(rowCounts()).isEqualTo(before);
    }

    private void validate(final String yaml, final int expectedStatus) throws Exception {
        mockMvc.perform(TestTeacherIdentity.withTeacherIdentity(post(PATH))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(JSON.writeValueAsString(Map.of("grading_config", yaml))))
                .andExpect(status().is(expectedStatus));
    }

    private Map<String, Long> rowCounts() {
        final Map<String, Long> counts = new LinkedHashMap<>();
        for (final String table : TABLES) {
            counts.put(table, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM " + table, Long.class));
        }
        return counts;
    }
}
