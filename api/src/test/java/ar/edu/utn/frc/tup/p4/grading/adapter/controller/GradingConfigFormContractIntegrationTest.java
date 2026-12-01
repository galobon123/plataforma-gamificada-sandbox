package ar.edu.utn.frc.tup.p4.grading.adapter.controller;

import ar.edu.utn.frc.tup.p4.AbstractPostgresMigrationTest;
import ar.edu.utn.frc.tup.p4.security.TestTeacherIdentity;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Objects;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import static org.hamcrest.Matchers.contains;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * HU-8.3-T11: the YAML the teacher form compiles is accepted, or rejected on
 * the field the form highlights, by the real validator against the V21 catalog.
 * {@code grading/form-canonical-v1.yml} is a byte-for-byte copy of the front
 * golden ({@code form-canonical-v1.golden.ts}, HU-8.3-T8): keep both identical.
 */
@SpringBootTest
@ActiveProfiles("test")
class GradingConfigFormContractIntegrationTest extends AbstractPostgresMigrationTest {

    private static final String PATH = "/api/sandbox/grading/config/validate";

    private static final ObjectMapper JSON = new ObjectMapper();

    @Autowired
    private WebApplicationContext webApplicationContext;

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
    @DisplayName("the canonical form YAML, with visibility: score, is valid with no warnings")
    void canonicalFormYamlIsValid() throws Exception {
        validate("form-canonical-v1.yml")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.valid").value(true))
                .andExpect(jsonPath("$.warnings").isEmpty());
    }

    @Test
    @DisplayName("cards adding up to 90 points are valid: points are relative weights (#722)")
    void pointsNotAddingUpTo100AreAccepted() throws Exception {
        validate("form-sum90.yml")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.valid").value(true));
    }

    @Test
    @DisplayName("a method of a class another card selects whole gives OVERLAP on the second card")
    void methodOfAWholeClassSelectedElsewhereOverlaps() throws Exception {
        validate("form-overlap.yml")
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.errors.length()").value(1))
                .andExpect(jsonPath("$.errors[0].field").value("suites[1].select.methods"))
                .andExpect(jsonPath("$.errors[0].params.rule").value("OVERLAP"))
                .andExpect(jsonPath("$.errors[0].params.otherSuiteIndex").value(0));
    }

    @Test
    @DisplayName("a class name that is not a Java name gives INVALID_FORMAT on its card")
    void invalidClassNameIsRejected() throws Exception {
        validate("form-bad-class.yml")
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.errors.length()").value(1))
                .andExpect(jsonPath("$.errors[0].field").value("suites[0].select.classes"))
                .andExpect(jsonPath("$.errors[0].params.rule").value("INVALID_FORMAT"));
    }

    @Test
    @DisplayName("three broken cards give three errors in card order")
    void threeBrokenCardsGiveThreeOrderedErrors() throws Exception {
        validate("form-multiple.yml")
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.params.errorCount").value(3))
                .andExpect(jsonPath("$.errors[*].field").value(contains(
                        "suites[0].select.classes", "suites[1].scoring", "suites[2].id")))
                .andExpect(jsonPath("$.errors[*].params.rule").value(contains(
                        "INVALID_FORMAT", "UNKNOWN_SCORING", "INVALID_FORMAT")));
    }

    private ResultActions validate(final String file) throws Exception {
        final String body = JSON.writeValueAsString(Map.of("grading_config", read(file)));
        return mockMvc.perform(TestTeacherIdentity.withTeacherIdentity(post(PATH))
                .contentType(MediaType.APPLICATION_JSON)
                .content(body));
    }

    private static String read(final String file) throws IOException {
        try (InputStream in = GradingConfigFormContractIntegrationTest.class.getResourceAsStream("/grading/" + file)) {
            return new String(Objects.requireNonNull(in, file).readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
