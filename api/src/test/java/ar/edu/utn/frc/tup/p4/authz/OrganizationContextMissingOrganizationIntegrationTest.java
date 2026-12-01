package ar.edu.utn.frc.tup.p4.authz;

import ar.edu.utn.frc.tup.p4.TestOrganizationIds;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = "authz.mode=off")
@ActiveProfiles("test")
class OrganizationContextMissingOrganizationIntegrationTest {

    private static final String ASSIGNMENT_PATH = "/api/sandbox/grading/targets/assignment";
    private static final String UNKNOWN_PATH = "/api/sandbox/unknown-resource";
    private static final String ORGANIZATION_REQUIRED_TYPE =
            "https://tpi.utn.frc/errors/organization-required";
    private static final String ORGANIZATION_MISMATCH_TYPE =
            "https://tpi.utn.frc/errors/organization-mismatch";

    @Autowired
    private WebApplicationContext webApplicationContext;

    @Autowired
    private OrganizationRequestFilter organizationModeRequestFilter;

    @Autowired
    private ObjectMapper objectMapper;

    private MockMvc mockMvc;

    @BeforeEach
    void setUpMockMvc() {
        mockMvc = MockMvcBuilders.webAppContextSetup(webApplicationContext)
                .addFilters(organizationModeRequestFilter)
                .apply(SecurityMockMvcConfigurers.springSecurity())
                .build();
    }

    @Test
    void personAndServiceWithoutOrganizationHeaderReceiveOrganizationRequired() throws Exception {
        final MvcResult personResult = mockMvc.perform(personRequest(get(ASSIGNMENT_PATH)
                        .param("tests_repo", "utn-tpi/tests")
                        .param("tests_path", "tp1/grading.yml")))
                .andExpect(status().isForbidden())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andReturn();
        final JsonNode personProblem = objectMapper.readTree(personResult.getResponse().getContentAsString());
        assertThat(personProblem.path("type").asText()).isEqualTo(ORGANIZATION_REQUIRED_TYPE);

        final JsonNode serviceProblem = objectMapper.readTree(mockMvc.perform(get(ASSIGNMENT_PATH)
                        .header("X-Principal-Type", "service")
                        .header("X-Service-Id", "practical-challenge-service"))
                .andExpect(status().isForbidden())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andReturn().getResponse().getContentAsString());
        assertThat(serviceProblem.path("type").asText()).isEqualTo(ORGANIZATION_REQUIRED_TYPE);
    }

    @Test
    void mismatchingQueryIsForbiddenAndMissingResourceStaysNotFound() throws Exception {
        final JsonNode mismatch = objectMapper.readTree(mockMvc.perform(personRequest(get(ASSIGNMENT_PATH)
                        .param("organization_id", "33333333-3333-4333-8333-333333333333"))
                        .header("X-Organization-Id", TestOrganizationIds.ORGANIZATION_ID.toString()))
                .andExpect(status().isForbidden())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andReturn().getResponse().getContentAsString());
        assertThat(mismatch.path("type").asText()).isEqualTo(ORGANIZATION_MISMATCH_TYPE);

        mockMvc.perform(personRequest(get(UNKNOWN_PATH))
                        .header("X-Organization-Id", TestOrganizationIds.ORGANIZATION_ID.toString()))
                .andExpect(status().isNotFound())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON));
    }

    @Test
    void malformedQueryIsBadRequest() throws Exception {
        mockMvc.perform(personRequest(get(ASSIGNMENT_PATH).param("organization_id", "bad"))
                        .header("X-Organization-Id", TestOrganizationIds.ORGANIZATION_ID.toString()))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON));
    }

    private static org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder personRequest(
            final org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder request) {
        return request.header("X-Principal-Type", "user")
                .header("X-User-Id", "55555555-5555-4555-8555-555555555555")
                .header("X-User-Roles", "PROFESSOR");
    }
}
