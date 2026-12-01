package ar.edu.utn.frc.tup.p4.grading.adapter.controller.stats;

import ar.edu.utn.frc.tup.p4.security.TestTeacherIdentity;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.is;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@ActiveProfiles("test")
class ChallengeStatisticsAuthorizationIntegrationTest {

    private static final String ENDPOINT = "/api/sandbox/grading/challenges/statistics";
    private static final String VALID_REPO = "utn-tpi/tests";
    private static final String VALID_PATH = "tp1/grading.yml";

    @Autowired
    private WebApplicationContext context;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        this.mockMvc = MockMvcBuilders.webAppContextSetup(context)
                .apply(SecurityMockMvcConfigurers.springSecurity())
                .build();
    }

    @Test
    @DisplayName("Teacher role is granted access (200 OK)")
    void teacherRoleIsGrantedAccess() throws Exception {
        mockMvc.perform(TestTeacherIdentity.withTeacherIdentity(
                        get(ENDPOINT)
                                .param("tests_repo", VALID_REPO)
                                .param("tests_path", VALID_PATH))
                        .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tests_repo", is(VALID_REPO)))
                .andExpect(jsonPath("$.tests_path", is(VALID_PATH)));
    }

    @Test
    @DisplayName("Student role is rejected with 403 Forbidden")
    void studentRoleIsRejectedWith403() throws Exception {
        mockMvc.perform(TestTeacherIdentity.withUserRoles(
                        get(ENDPOINT)
                                .param("tests_repo", VALID_REPO)
                                .param("tests_path", VALID_PATH),
                        "STUDENT")
                        .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code", is("FORBIDDEN")));
    }

    @Test
    @DisplayName("Request without authentication is rejected with 401 Unauthorized")
    void requestWithoutAuthenticationIsRejectedWith401() throws Exception {
        mockMvc.perform(get(ENDPOINT)
                        .param("tests_repo", VALID_REPO)
                        .param("tests_path", VALID_PATH)
                        .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code", is("UNAUTHENTICATED")));
    }

    @ParameterizedTest(name = "[{index}] {0}={1} returns 400 VALIDATION_ERROR")
    @CsvSource({
            "tests_repo,bad repo",
            "tests_path,../etc/passwd",
            "pass_threshold,100.5",
            "pass_threshold,-1",
            "max_failed_tests,0",
            "max_failed_tests,101"
    })
    @DisplayName("Invalid parameter returns 400 VALIDATION_ERROR with errors[] (not 500)")
    void invalidParameterReturns400WithErrors(final String param, final String value) throws Exception {
        mockMvc.perform(TestTeacherIdentity.withTeacherIdentity(
                        get(ENDPOINT)
                                .param("tests_repo", VALID_REPO)
                                .param("tests_path", VALID_PATH)
                                .param(param, value))
                        .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code", is("VALIDATION_ERROR")))
                .andExpect(jsonPath("$.errors[*].field", hasItem(param)));
    }

    @Test
    @DisplayName("Valid optional parameters in range return 200")
    void validOptionalParametersReturn200() throws Exception {
        mockMvc.perform(TestTeacherIdentity.withTeacherIdentity(
                        get(ENDPOINT)
                                .param("tests_repo", VALID_REPO)
                                .param("tests_path", VALID_PATH)
                                .param("pass_threshold", "75.5")
                                .param("max_failed_tests", "100"))
                        .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk());
    }
}
