package ar.edu.utn.frc.tup.p4.grading.adapter.controller.config;

import ar.edu.utn.frc.tup.p4.authz.OrganizationRequestFilter;
import ar.edu.utn.frc.tup.p4.grading.GradingProfileFixtures;
import ar.edu.utn.frc.tup.p4.grading.domain.port.GradingProfileCatalog;
import ar.edu.utn.frc.tup.p4.security.TestServiceIdentity;
import ar.edu.utn.frc.tup.p4.security.TestTeacherIdentity;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@ActiveProfiles("test")
@Import(GradingConfigValidationControllerTest.CatalogConfig.class)
class GradingConfigValidationControllerTest {

    private static final String PATH = "/api/sandbox/grading/config/validate";

    private static final ObjectMapper JSON = new ObjectMapper();

    private static final String CANONICAL_YAML = """
            schemaVersion: 1
            profile: java21-junit
            limits:
              timeoutSec: 60
              memoryMb: 512
            suites:
              - id: basicos
                name: "Casos basicos"
                points: 40
                select: { classes: ["ar.edu.utn.dijkstra.BasicDijkstraTest"] }
                scoring: proportional
              - id: bordes
                name: "Casos borde"
                points: 60
                select: { classes: ["ar.edu.utn.dijkstra.EdgeCasesTest"] }
                scoring: all_or_nothing
            """;

    private static final String YAML_SUM_90 = CANONICAL_YAML.replace("points: 60", "points: 50");

    private static final String FIXED_DETAIL = "The grading configuration has errors.";

    private static final String YAML_WITH_IMAGE = CANONICAL_YAML.replace(
            "profile: java21-junit\n",
            "profile: java21-junit\nimage: runner-java21-junit@sha256:5896a2f441065c71d6006f1d2348507567794bfa\n");

    /** The test profile runs H2 without Flyway: the catalog table is empty. */
    @TestConfiguration
    static class CatalogConfig {

        @Bean
        @Primary
        GradingProfileCatalog fixtureGradingProfileCatalog() {
            return GradingProfileFixtures.catalog(GradingProfileFixtures.JAVA21_DEFAULT,
                    GradingProfileFixtures.JAVA_SPRING_WITH_MINIMUMS);
        }
    }

    @Autowired
    private WebApplicationContext webApplicationContext;

    @Autowired
    private OrganizationRequestFilter organizationModeRequestFilter;

    private MockMvc mockMvc;

    @BeforeEach
    void setUpMockMvc() {
        this.mockMvc = MockMvcBuilders.webAppContextSetup(this.webApplicationContext)
                .addFilters(organizationModeRequestFilter)
                .apply(SecurityMockMvcConfigurers.springSecurity())
                .build();
    }

    @Test
    @DisplayName("a teacher validating the canonical YAML without image gets 200, valid and no warnings")
    void validCanonicalYamlReturns200() throws Exception {
        mockMvc.perform(asTeacher(validate(body(CANONICAL_YAML))))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.valid").value(true))
                .andExpect(jsonPath("$.warnings").isEmpty());
    }

    @Test
    @DisplayName("points adding up to 90 are valid: points are relative weights (#722)")
    void sumOf90IsAccepted() throws Exception {
        mockMvc.perform(asTeacher(validate(body(YAML_SUM_90))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.valid").value(true));
    }

    @Test
    @DisplayName("three errors in different suites give three entries, each on its suite (HU-8.3-T3)")
    void threeErrorsInDifferentSuitesGiveThreeEntries() throws Exception {
        final String yaml = CANONICAL_YAML.replace("scoring: proportional", "scoring: lenient")
                .replace("points: 60", "points: 0")
                + """
                  - id: "bad id!"
                    name: "Extra"
                    points: 10
                    select: { classes: ["ar.edu.utn.dijkstra.ExtraTest"] }
                    scoring: proportional
                """;

        mockMvc.perform(asTeacher(validate(body(yaml))))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.params.errorCount").value(3))
                .andExpect(jsonPath("$.errors[*].field").value(contains(
                        "suites[0].scoring", "suites[1].points", "suites[2].id")))
                .andExpect(jsonPath("$.errors[?(@.field=='suites[1].points')].params.rule")
                        .value(contains("NON_POSITIVE")))
                .andExpect(jsonPath("$.errors[?(@.field=='suites[1].points')].params.min").value(contains(1)))
                .andExpect(jsonPath("$.errors[?(@.field=='suites[1].points')].code")
                        .value(contains("VALIDATION_INVALID_VALUE")));
    }

    @Test
    @DisplayName("the 422 never carries a value of the YAML received (HU-8.3-T3)")
    void theBodyNeverEchoesTheYaml() throws Exception {
        final String yaml = CANONICAL_YAML.replace("profile: java21-junit", "profile: SECRET-1")
                .replace("scoring: proportional", "scoring: SECRET-2")
                .replace("ar.edu.utn.dijkstra.EdgeCasesTest", "SECRET 3");

        mockMvc.perform(asTeacher(validate(body(yaml))))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.params.errorCount").value(3))
                .andExpect(content().string(not(containsString("SECRET"))));
    }

    @Test
    @DisplayName("over 50 errors list the first 50 and count all of them (HU-8.3-T3)")
    void moreThan50ErrorsAreCappedButCounted() throws Exception {
        final StringBuilder yaml = new StringBuilder("schemaVersion: 1\nprofile: java21-junit\nsuites:\n");
        for (int i = 0; i < 60; i++) {
            yaml.append("  - id: s").append(i).append("\n    name: \"S\"\n    points: 0\n")
                    .append("    select: { classes: [\"ej4.T").append(i).append("\"] }\n    scoring: proportional\n");
        }

        mockMvc.perform(asTeacher(validate(body(yaml.toString()))))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.params.errorCount").value(60))
                .andExpect(jsonPath("$.errors.length()").value(50))
                .andExpect(jsonPath("$.errors[49].field").value("suites[49].points"));
    }

    @Test
    @DisplayName("a YAML that still carries image is valid and warns DEPRECATED_IGNORED on image")
    void yamlWithImageReturns200WithWarning() throws Exception {
        mockMvc.perform(asTeacher(validate(body(YAML_WITH_IMAGE))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.valid").value(true))
                .andExpect(jsonPath("$.warnings.length()").value(1))
                .andExpect(jsonPath("$.warnings[0].field").value("image"))
                .andExpect(jsonPath("$.warnings[0].code").value("DEPRECATED_IGNORED"));
    }

    @Test
    @DisplayName("a YAML that mixes an analysis block into the tests gives 422 UNKNOWN_KEY on it (HU-12.3-T3)")
    void yamlMixingAnAnalysisBlockReturns422OnTheKey() throws Exception {
        final String yaml = CANONICAL_YAML + """
                analysis:
                  tool: pmd
                  rules: [GodClass]
                """;

        mockMvc.perform(asTeacher(validate(body(yaml))))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("SANDBOX_INVALID_GRADING_CONFIG"))
                .andExpect(jsonPath("$.params.errorCount").value(1))
                .andExpect(jsonPath("$.errors[0].field").value("analysis"))
                .andExpect(jsonPath("$.errors[0].code").value("VALIDATION_INVALID_VALUE"))
                .andExpect(jsonPath("$.errors[0].params.rule").value("UNKNOWN_KEY"));
    }

    @Test
    @DisplayName("a YAML syntax error gives 422 SANDBOX_INVALID_GRADING_CONFIG")
    void yamlSyntaxErrorReturns422() throws Exception {
        mockMvc.perform(asTeacher(validate(body("schemaVersion: 1\nsuites: [unclosed"))))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("SANDBOX_INVALID_GRADING_CONFIG"))
                .andExpect(jsonPath("$.errors[0].field").value("grading_config"))
                .andExpect(jsonPath("$.errors[0].code").value("VALIDATION_INVALID_FORMAT"))
                .andExpect(jsonPath("$.errors[0].params.rule").value("YAML_SYNTAX"))
                .andExpect(jsonPath("$.errors[0].params.line").value(2));
    }

    @Test
    @DisplayName("the camelCase key gradingConfig is unknown and gives 400 BAD_REQUEST")
    void unknownJsonKeyReturns400() throws Exception {
        final String camelCase = JSON.writeValueAsString(Map.of("gradingConfig", CANONICAL_YAML));

        // An unreadable body is BAD_REQUEST; VALIDATION_ERROR is for @NotBlank and @Size (#287).
        mockMvc.perform(asTeacher(validate(camelCase)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("BAD_REQUEST"))
                .andExpect(jsonPath("$.errors").isEmpty());
    }

    @Test
    @DisplayName("a blank grading_config gives 400 VALIDATION_ERROR on grading_config")
    void blankConfigReturns400() throws Exception {
        mockMvc.perform(asTeacher(validate(body("   "))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.errors[0].field").value("grading_config"));
    }

    @Test
    @DisplayName("over 256 KiB in UTF-8 but under 262144 characters gives 400 VALIDATION_ERROR")
    void oversizedInBytesReturns400() throws Exception {
        final String twoByteChars = CANONICAL_YAML + "#" + "ñ".repeat(131_100);

        mockMvc.perform(asTeacher(validate(body(twoByteChars))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.params.field").value("grading_config"))
                .andExpect(jsonPath("$.params.max_bytes").value(262_144))
                .andExpect(jsonPath("$.errors[0].field").value("grading_config"))
                .andExpect(jsonPath("$.errors[0].code").value("VALIDATION_TOO_LONG"))
                .andExpect(jsonPath("$.errors[0].params.max").value(262_144));
    }

    @Test
    @DisplayName("a grading_config of exactly 256 KiB in UTF-8 passes the size check")
    void exact256KiBPassesSizeCheck() throws Exception {
        final byte[] canonicalBytes = CANONICAL_YAML.getBytes(StandardCharsets.UTF_8);
        final int paddingNeeded = 262_144 - canonicalBytes.length;
        final String exactSize = CANONICAL_YAML + "#" + "a".repeat(paddingNeeded - 1);

        mockMvc.perform(asTeacher(validate(body(exactSize))))
                .andExpect(status().isOk());
    }

    @Test
    @DisplayName("a grading_config of 256 KiB + 1 byte in UTF-8 gives 400 VALIDATION_ERROR")
    void oneByteOver256KiBReturns400() throws Exception {
        final byte[] canonicalBytes = CANONICAL_YAML.getBytes(StandardCharsets.UTF_8);
        final int paddingNeeded = 262_145 - canonicalBytes.length;
        final String oversized = CANONICAL_YAML + "#" + "a".repeat(paddingNeeded - 3) + "ñ";

        mockMvc.perform(asTeacher(validate(body(oversized))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.params.field").value("grading_config"))
                .andExpect(jsonPath("$.params.max_bytes").value(262_144))
                .andExpect(jsonPath("$.errors[0].field").value("grading_config"))
                .andExpect(jsonPath("$.errors[0].code").value("VALIDATION_TOO_LONG"))
                .andExpect(jsonPath("$.errors[0].params.max").value(262_144));
    }

    @Test
    @DisplayName("a grading_config over 262144 characters gives 400 VALIDATION_ERROR")
    void oversizedConfigReturns400() throws Exception {
        final String oversized = CANONICAL_YAML + "#" + "x".repeat(262_144);

        mockMvc.perform(asTeacher(validate(body(oversized))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
    }

    @Test
    @DisplayName("a request without identity gives 401 UNAUTHENTICATED")
    void noIdentityReturns401() throws Exception {
        mockMvc.perform(validate(body(CANONICAL_YAML)))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
    }

    @Test
    @DisplayName("a STUDENT gets 403 FORBIDDEN")
    void studentReturns403() throws Exception {
        mockMvc.perform(TestTeacherIdentity.withUserRoles(validate(body(CANONICAL_YAML)), "STUDENT"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }

    @Test
    @DisplayName("a service with MS and the executions scope gets 200 (HU-9.3-T1)")
    void serviceWithScopeReturns200() throws Exception {
        mockMvc.perform(TestServiceIdentity.withServiceIdentity(validate(body(CANONICAL_YAML))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.valid").value(true));
    }

    @Test
    @DisplayName("a configuration with valid retiredIds returns 200, valid: true and no warnings")
    void validYamlWithRetiredIdsReturns200() throws Exception {
        final String yaml = CANONICAL_YAML + "retiredIds: [viejo, viejo2]\n";
        mockMvc.perform(asTeacher(validate(body(yaml))))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.valid").value(true))
                .andExpect(jsonPath("$.warnings").isEmpty());
    }

    @Test
    @DisplayName("a suite using a retired id returns 422 with rule ID_RETIRED on suites[0].id")
    void suiteWithRetiredIdReturns422WithIdRetired() throws Exception {
        final String yaml = CANONICAL_YAML + "retiredIds: [basicos]\n";
        mockMvc.perform(asTeacher(validate(body(yaml))))
                .andExpect(status().isUnprocessableContent())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("SANDBOX_INVALID_GRADING_CONFIG"))
                .andExpect(jsonPath("$.detail").value(FIXED_DETAIL))
                .andExpect(jsonPath("$.params.errorCount").value(1))
                .andExpect(jsonPath("$.errors.length()").value(1))
                .andExpect(jsonPath("$.errors[0].field").value("suites[0].id"))
                .andExpect(jsonPath("$.errors[0].code").value("VALIDATION_INVALID_VALUE"))
                .andExpect(jsonPath("$.errors[0].params.rule").value("ID_RETIRED"));
    }

    @Test
    @DisplayName("a suite using a retired id with different case returns 422 with rule ID_RETIRED")
    void suiteWithUppercaseRetiredIdReturns422WithIdRetired() throws Exception {
        final String yaml = CANONICAL_YAML + "retiredIds: [BASICOS]\n";
        mockMvc.perform(asTeacher(validate(body(yaml))))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.errors[0].field").value("suites[0].id"))
                .andExpect(jsonPath("$.errors[0].params.rule").value("ID_RETIRED"));
    }

    @Test
    @DisplayName("retiredIds as scalar string returns 422 with rule INVALID_FORMAT on retiredIds")
    void retiredIdsAsScalarReturns422() throws Exception {
        final String yaml = CANONICAL_YAML + "retiredIds: viejo\n";
        mockMvc.perform(asTeacher(validate(body(yaml))))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("SANDBOX_INVALID_GRADING_CONFIG"))
                .andExpect(jsonPath("$.errors[0].field").value("retiredIds"))
                .andExpect(jsonPath("$.errors[0].code").value("VALIDATION_INVALID_FORMAT"))
                .andExpect(jsonPath("$.errors[0].params.rule").value("INVALID_FORMAT"));
    }

    @Test
    @DisplayName("retiredIds item with invalid characters returns 422 with rule INVALID_FORMAT on the element")
    void retiredIdsInvalidItemReturns422() throws Exception {
        final String yaml = CANONICAL_YAML + "retiredIds: [ok, \"bad id!\"]\n";
        mockMvc.perform(asTeacher(validate(body(yaml))))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.errors[0].field").value("retiredIds[1]"))
                .andExpect(jsonPath("$.errors[0].code").value("VALIDATION_INVALID_FORMAT"))
                .andExpect(jsonPath("$.errors[0].params.rule").value("INVALID_FORMAT"));
    }

    @Test
    @DisplayName("retiredIds item duplicated returns 422 with rule DUPLICATE_ENTRY on the duplicate")
    void retiredIdsDuplicateItemReturns422() throws Exception {
        final String yaml = CANONICAL_YAML + "retiredIds: [viejo, VIEJO]\n";
        mockMvc.perform(asTeacher(validate(body(yaml))))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.errors[0].field").value("retiredIds[1]"))
                .andExpect(jsonPath("$.errors[0].code").value("VALIDATION_INVALID_VALUE"))
                .andExpect(jsonPath("$.errors[0].params.rule").value("DUPLICATE_ENTRY"));
    }

    @Test
    @DisplayName("custom limits within profile maximum (120s, 1024MB) return 200 and valid: true")
    void limitsWithinProfileMaxAcceptedReturns200() throws Exception {
        final String yaml = CANONICAL_YAML.replace(
                "limits:\n  timeoutSec: 60\n  memoryMb: 512",
                "limits:\n  timeoutSec: 120\n  memoryMb: 1024");
        mockMvc.perform(asTeacher(validate(body(yaml))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.valid").value(true));
    }

    @Test
    @DisplayName("timeoutSec exceeding profile maximum returns 422 with rule LIMIT_EXCEEDED and max")
    void timeoutSecExceedingProfileMaxReturns422() throws Exception {
        final String yaml = CANONICAL_YAML.replace("timeoutSec: 60", "timeoutSec: 121");
        mockMvc.perform(asTeacher(validate(body(yaml))))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("SANDBOX_INVALID_GRADING_CONFIG"))
                .andExpect(jsonPath("$.errors[0].field").value("limits.timeoutSec"))
                .andExpect(jsonPath("$.errors[0].code").value("VALIDATION_INVALID_VALUE"))
                .andExpect(jsonPath("$.errors[0].params.rule").value("LIMIT_EXCEEDED"))
                .andExpect(jsonPath("$.errors[0].params.max").value(120));
    }

    @Test
    @DisplayName("memoryMb exceeding profile maximum returns 422 with rule LIMIT_EXCEEDED and max")
    void memoryMbExceedingProfileMaxReturns422() throws Exception {
        final String yaml = CANONICAL_YAML.replace("memoryMb: 512", "memoryMb: 1025");
        mockMvc.perform(asTeacher(validate(body(yaml))))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("SANDBOX_INVALID_GRADING_CONFIG"))
                .andExpect(jsonPath("$.errors[0].field").value("limits.memoryMb"))
                .andExpect(jsonPath("$.errors[0].code").value("VALIDATION_INVALID_VALUE"))
                .andExpect(jsonPath("$.errors[0].params.rule").value("LIMIT_EXCEEDED"))
                .andExpect(jsonPath("$.errors[0].params.max").value(1024));
    }

    private static final String SPRING_YAML = CANONICAL_YAML.replace("profile: java21-junit", "profile: java21-spring")
            .replace("timeoutSec: 60", "timeoutSec: %d").replace("memoryMb: 512", "memoryMb: %d");

    @Test
    @DisplayName("timeoutSec below the profile minimum returns 422 with rule LIMIT_BELOW_MINIMUM and min")
    void timeoutSecBelowProfileMinimumReturns422() throws Exception {
        mockMvc.perform(asTeacher(validate(body(SPRING_YAML.formatted(39, 512)))))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("SANDBOX_INVALID_GRADING_CONFIG"))
                .andExpect(jsonPath("$.errors[0].field").value("limits.timeoutSec"))
                .andExpect(jsonPath("$.errors[0].code").value("VALIDATION_INVALID_VALUE"))
                .andExpect(jsonPath("$.errors[0].params.rule").value("LIMIT_BELOW_MINIMUM"))
                .andExpect(jsonPath("$.errors[0].params.min").value(40));
    }

    @Test
    @DisplayName("memoryMb below the profile minimum returns 422 with rule LIMIT_BELOW_MINIMUM and min")
    void memoryMbBelowProfileMinimumReturns422() throws Exception {
        mockMvc.perform(asTeacher(validate(body(SPRING_YAML.formatted(60, 256)))))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.errors[0].field").value("limits.memoryMb"))
                .andExpect(jsonPath("$.errors[0].params.rule").value("LIMIT_BELOW_MINIMUM"))
                .andExpect(jsonPath("$.errors[0].params.min").value(320));
    }

    @Test
    @DisplayName("limits exactly at the profile minimum return 200 and valid: true")
    void limitsAtProfileMinimumReturn200() throws Exception {
        mockMvc.perform(asTeacher(validate(body(SPRING_YAML.formatted(40, 320)))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.valid").value(true));
    }

    private static MockHttpServletRequestBuilder validate(final String json) {
        return post(PATH).contentType(MediaType.APPLICATION_JSON).content(json);
    }

    private static MockHttpServletRequestBuilder asTeacher(final MockHttpServletRequestBuilder builder) {
        return TestTeacherIdentity.withTeacherIdentity(builder);
    }

    private static String body(final String yaml) throws Exception {
        return JSON.writeValueAsString(Map.of("grading_config", yaml));
    }

    @Test
    @DisplayName("non-string image field returns 422 with INVALID_FORMAT")
    void nonStringImageReturns422() throws Exception {
        final String yaml = CANONICAL_YAML.replace(
                "profile: java21-junit\n",
                "profile: java21-junit\nimage: 12345\n");
        mockMvc.perform(asTeacher(validate(body(yaml))))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("SANDBOX_INVALID_GRADING_CONFIG"))
                .andExpect(jsonPath("$.errors[0].field").value("image"))
                .andExpect(jsonPath("$.errors[0].params.rule").value("INVALID_FORMAT"));
    }

}
