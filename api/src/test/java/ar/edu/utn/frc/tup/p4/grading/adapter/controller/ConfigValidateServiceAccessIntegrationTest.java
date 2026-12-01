package ar.edu.utn.frc.tup.p4.grading.adapter.controller;

import ar.edu.utn.frc.tup.p4.grading.GradingProfileFixtures;
import ar.edu.utn.frc.tup.p4.grading.domain.port.GradingProfileCatalog;
import ar.edu.utn.frc.tup.p4.security.TestServiceIdentity;
import ar.edu.utn.frc.tup.p4.security.TestTeacherIdentity;
import com.fasterxml.jackson.databind.ObjectMapper;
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

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Access matrix of {@code POST /grading/config/validate} for the G05 service (HU-9.3-T1).
 */
@SpringBootTest
@ActiveProfiles("test")
@Import(ConfigValidateServiceAccessIntegrationTest.CatalogConfig.class)
class ConfigValidateServiceAccessIntegrationTest {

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

    private static final String YAML_INVALID_POINTS = CANONICAL_YAML.replace("points: 60", "points: 0");

    /** The test profile runs H2 without Flyway: the catalog table is empty. */
    @TestConfiguration
    static class CatalogConfig {

        @Bean
        @Primary
        GradingProfileCatalog fixtureGradingProfileCatalog() {
            return GradingProfileFixtures.catalog();
        }
    }

    @Autowired
    private WebApplicationContext webApplicationContext;

    private MockMvc mockMvc;

    @BeforeEach
    void setUpMockMvc() {
        this.mockMvc = MockMvcBuilders.webAppContextSetup(this.webApplicationContext)
                .apply(SecurityMockMvcConfigurers.springSecurity())
                .build();
    }

    @Test
    @DisplayName("a service with MS and the executions scope gets 200")
    void serviceWithMsAndScopeReturns200() throws Exception {
        mockMvc.perform(TestServiceIdentity.withServiceIdentity(validate(body(CANONICAL_YAML))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.valid").value(true))
                .andExpect(jsonPath("$.warnings").isEmpty());
    }

    @Test
    @DisplayName("a service with MS but without the scope gets 403 FORBIDDEN")
    void serviceWithMsWithoutScopeReturns403() throws Exception {
        mockMvc.perform(serviceWithScopes("MS"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }

    @Test
    @DisplayName("a service with the scope but without MS gets 403 FORBIDDEN")
    void serviceWithScopeWithoutMsReturns403() throws Exception {
        mockMvc.perform(serviceWithScopes("sandbox.executions.use"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }

    @Test
    @DisplayName("a user with the teacher role gets 200")
    void teacherReturns200() throws Exception {
        mockMvc.perform(TestTeacherIdentity.withTeacherIdentity(validate(body(CANONICAL_YAML))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.valid").value(true));
    }

    @Test
    @DisplayName("a STUDENT gets 403 FORBIDDEN")
    void studentReturns403() throws Exception {
        mockMvc.perform(TestTeacherIdentity.withUserRoles(validate(body(CANONICAL_YAML)), "STUDENT"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }

    @Test
    @DisplayName("a user calling itself MS gets 403 FORBIDDEN")
    void userWithRoleMsReturns403() throws Exception {
        mockMvc.perform(TestTeacherIdentity.withUserRoles(validate(body(CANONICAL_YAML)), "MS"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }

    @Test
    @DisplayName("a service calling with scope ROLE_PROFESSOR alone gets 401 UNAUTHENTICATED (issue #299)")
    void serviceWithOnlyRoleProfessorScopeReturns401() throws Exception {
        mockMvc.perform(serviceWithScopes("ROLE_PROFESSOR"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
    }

    @Test
    @DisplayName("a service calling with MS and scope ROLE_PROFESSOR gets 403 FORBIDDEN (issue #299)")
    void serviceWithMsAndRoleProfessorScopeReturns403() throws Exception {
        mockMvc.perform(serviceWithScopes("MS,ROLE_PROFESSOR"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }

    @Test
    @DisplayName("a request without identity gets 401 UNAUTHENTICATED")
    void noIdentityReturns401() throws Exception {
        mockMvc.perform(validate(body(CANONICAL_YAML)))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
    }

    @Test
    @DisplayName("a service call answers exactly as the teacher call, for a valid and an invalid YAML")
    void theServiceCallValidatesTheSameWayAsTheTeacherCall() throws Exception {
        for (final String yaml : new String[] {CANONICAL_YAML, YAML_INVALID_POINTS}) {
            final var asTeacher = mockMvc.perform(
                    TestTeacherIdentity.withTeacherIdentity(validate(body(yaml)))).andReturn().getResponse();
            final var asService = mockMvc.perform(
                    TestServiceIdentity.withServiceIdentity(validate(body(yaml)))).andReturn().getResponse();

            assertThat(asService.getStatus()).isEqualTo(asTeacher.getStatus());
            assertThat(asService.getContentAsString()).isEqualTo(asTeacher.getContentAsString());
        }
        mockMvc.perform(TestServiceIdentity.withServiceIdentity(validate(body(YAML_INVALID_POINTS))))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("SANDBOX_INVALID_GRADING_CONFIG"));
    }

    @Test
    @DisplayName("a service call carries no X-User-Id and still gets 200")
    void aServiceCallDoesNotNeedAUserId() throws Exception {
        final MockHttpServletRequestBuilder request = TestServiceIdentity.withServiceIdentity(
                validate(body(CANONICAL_YAML)));

        mockMvc.perform(request)
                .andExpect(status().isOk());
        assertThat(request.buildRequest(webApplicationContext.getServletContext()).getHeader("X-User-Id"))
                .isNull();
    }

    private MockHttpServletRequestBuilder serviceWithScopes(final String scopes) throws Exception {
        return validate(body(CANONICAL_YAML))
                .header("X-Principal-Type", "service")
                .header("X-Service-Id", "test-service")
                .header("X-Service-Scopes", scopes);
    }

    private static MockHttpServletRequestBuilder validate(final String json) {
        return post(PATH).contentType(MediaType.APPLICATION_JSON).content(json);
    }

    private static String body(final String yaml) throws Exception {
        return JSON.writeValueAsString(Map.of("grading_config", yaml));
    }
}
