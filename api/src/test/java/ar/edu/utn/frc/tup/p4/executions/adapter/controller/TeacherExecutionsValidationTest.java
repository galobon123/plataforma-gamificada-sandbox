package ar.edu.utn.frc.tup.p4.executions.adapter.controller;

import ar.edu.utn.frc.tup.p4.security.TestTeacherIdentity;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import static org.hamcrest.Matchers.anyOf;
import static org.hamcrest.Matchers.is;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * HTTP validation, parameter boundaries, date ordering and security tests for {@code GET /admin/executions}.
 */
@SpringBootTest
@ActiveProfiles("test")
@SuppressWarnings("PMD.AvoidDuplicateLiterals")
class TeacherExecutionsValidationTest {

    private static final String ADMIN_EXECUTIONS = "/api/sandbox/admin/executions";
    private static final String REPO = "utn-tpi/challenge-tests";
    private static final String PATH = "tp1/grading.yml";
    private static final String CODE_PATH = "$.code";
    private static final String VALIDATION_ERROR = "VALIDATION_ERROR";
    private static final String FORBIDDEN_CODE = "FORBIDDEN";
    private static final String UNAUTHENTICATED_CODE = "UNAUTHENTICATED";
    private static final String METHOD_NOT_ALLOWED = "METHOD_NOT_ALLOWED";

    @Autowired
    private WebApplicationContext webApplicationContext;

    private MockMvc mockMvc;

    @BeforeEach
    void setUpMockMvc() {
        this.mockMvc = MockMvcBuilders.webAppContextSetup(this.webApplicationContext)
                .apply(SecurityMockMvcConfigurers.springSecurity())
                .build();
    }

    private MockHttpServletRequestBuilder teacherQuery() {
        return TestTeacherIdentity.withTeacherIdentity(get(ADMIN_EXECUTIONS)
                .param("tests_repo", REPO)
                .param("tests_path", PATH));
    }

    @Test
    @DisplayName("GET /admin/executions rejects from after to with 400 VALIDATION_ERROR")
    void listRejectsFromAfterTo() throws Exception {
        mockMvc.perform(teacherQuery()
                        .param("from", "2026-10-24T12:00:00Z")
                        .param("to", "2026-10-24T10:00:00Z"))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath(CODE_PATH, is(VALIDATION_ERROR)))
                .andExpect(jsonPath("$.detail", is("from must not be after to")));
    }

    @ParameterizedTest
    @ValueSource(strings = {"invalid-date", "2026-99-99", "12345", "yesterday"})
    @DisplayName("GET /admin/executions rejects malformed from/to dates with 400 VALIDATION_ERROR")
    void listRejectsMalformedDates(final String malformedDate) throws Exception {
        mockMvc.perform(teacherQuery().param("from", malformedDate))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath(CODE_PATH, is(VALIDATION_ERROR)));

        mockMvc.perform(teacherQuery().param("to", malformedDate))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath(CODE_PATH, is(VALIDATION_ERROR)));
    }

    @Test
    @DisplayName("GET /admin/executions rejects missing tests_repo or tests_path with 400 VALIDATION_ERROR")
    void listRequiresChallengeParameters() throws Exception {
        mockMvc.perform(TestTeacherIdentity.withTeacherIdentity(get(ADMIN_EXECUTIONS).param("tests_path", PATH)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath(CODE_PATH, is(VALIDATION_ERROR)))
                .andExpect(jsonPath("$.errors[0].field", anyOf(is("tests_repo"), is("testsRepo"))));

        mockMvc.perform(TestTeacherIdentity.withTeacherIdentity(get(ADMIN_EXECUTIONS).param("tests_repo", REPO)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath(CODE_PATH, is(VALIDATION_ERROR)))
                .andExpect(jsonPath("$.errors[0].field", anyOf(is("tests_path"), is("testsPath"))));
    }

    @ParameterizedTest
    @ValueSource(strings = {"../invalid/path", "/absolute/path", "path/with/../traversal"})
    @DisplayName("GET /admin/executions rejects invalid tests_path pattern with 400 VALIDATION_ERROR")
    void listRejectsInvalidTestsPathPattern(final String invalidPath) throws Exception {
        mockMvc.perform(TestTeacherIdentity.withTeacherIdentity(get(ADMIN_EXECUTIONS)
                        .param("tests_repo", REPO)
                        .param("tests_path", invalidPath)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath(CODE_PATH, is(VALIDATION_ERROR)))
                .andExpect(jsonPath("$.errors[0].field", anyOf(is("tests_path"), is("testsPath"))));
    }

    @ParameterizedTest
    @ValueSource(strings = {"invalid repo format", "owner/repo/extra", "repo-only"})
    @DisplayName("GET /admin/executions rejects invalid tests_repo pattern with 400 VALIDATION_ERROR")
    void listRejectsInvalidTestsRepoPattern(final String invalidRepo) throws Exception {
        mockMvc.perform(TestTeacherIdentity.withTeacherIdentity(get(ADMIN_EXECUTIONS)
                        .param("tests_repo", invalidRepo)
                        .param("tests_path", PATH)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath(CODE_PATH, is(VALIDATION_ERROR)))
                .andExpect(jsonPath("$.errors[0].field", anyOf(is("tests_repo"), is("testsRepo"))));
    }

    @Test
    @DisplayName("GET /admin/executions rejects empty attempt_id with 400 VALIDATION_ERROR")
    void listRejectsEmptyAttemptId() throws Exception {
        mockMvc.perform(teacherQuery().param("attempt_id", ""))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath(CODE_PATH, is(VALIDATION_ERROR)))
                .andExpect(jsonPath("$.errors[0].field", anyOf(is("attempt_id"), is("attemptId"))));
    }

    @Test
    @DisplayName("GET /admin/executions rejects oversized attempt_id (>100 chars) with 400 VALIDATION_ERROR")
    void listRejectsOversizedAttemptId() throws Exception {
        final String oversized = "a".repeat(101);
        mockMvc.perform(teacherQuery().param("attempt_id", oversized))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath(CODE_PATH, is(VALIDATION_ERROR)))
                .andExpect(jsonPath("$.errors[0].field", anyOf(is("attempt_id"), is("attemptId"))));
    }

    @Test
    @DisplayName("GET /admin/executions rejects invalid status enum with 400 VALIDATION_ERROR")
    void listRejectsInvalidStatusEnum() throws Exception {
        mockMvc.perform(teacherQuery().param("status", "INVALID_STATUS_CODE"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath(CODE_PATH, is(VALIDATION_ERROR)))
                .andExpect(jsonPath("$.errors[0].field", is("status")));
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "101", "-1"})
    @DisplayName("GET /admin/executions rejects invalid size (0, 101, negative) with 400 VALIDATION_ERROR")
    void listRejectsInvalidSize(final String size) throws Exception {
        mockMvc.perform(teacherQuery().param("size", size))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath(CODE_PATH, is(VALIDATION_ERROR)))
                .andExpect(jsonPath("$.errors[0].field", is("size")));
    }

    @ParameterizedTest
    @ValueSource(strings = {"-1", "-50"})
    @DisplayName("GET /admin/executions rejects negative page with 400 VALIDATION_ERROR")
    void listRejectsNegativePage(final String page) throws Exception {
        mockMvc.perform(teacherQuery().param("page", page))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath(CODE_PATH, is(VALIDATION_ERROR)))
                .andExpect(jsonPath("$.errors[0].field", is("page")));
    }

    @Test
    @DisplayName("GET /admin/executions security matrix: student, anonymous, and unprivileged service are rejected")
    void listSecurityMatrix() throws Exception {
        mockMvc.perform(get(ADMIN_EXECUTIONS).param("tests_repo", REPO).param("tests_path", PATH))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath(CODE_PATH, is(UNAUTHENTICATED_CODE)));

        mockMvc.perform(TestTeacherIdentity.withUserRoles(get(ADMIN_EXECUTIONS)
                                .param("tests_repo", REPO).param("tests_path", PATH), "STUDENT"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath(CODE_PATH, is(FORBIDDEN_CODE)));

        mockMvc.perform(get(ADMIN_EXECUTIONS)
                        .param("tests_repo", REPO).param("tests_path", PATH)
                        .header("X-Principal-Type", "service")
                        .header("X-Service-Id", "worker-1")
                        .header("X-Service-Scopes", "MS"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath(CODE_PATH, is(FORBIDDEN_CODE)));
    }

    @Test
    @DisplayName("GET /admin/executions rejects wrong HTTP methods with 405 METHOD_NOT_ALLOWED")
    void listRejectsWrongHttpMethods() throws Exception {
        mockMvc.perform(TestTeacherIdentity.withTeacherIdentity(post(ADMIN_EXECUTIONS)))
                .andExpect(status().isMethodNotAllowed())
                .andExpect(jsonPath(CODE_PATH, is(METHOD_NOT_ALLOWED)));

        mockMvc.perform(TestTeacherIdentity.withTeacherIdentity(delete(ADMIN_EXECUTIONS)))
                .andExpect(status().isMethodNotAllowed())
                .andExpect(jsonPath(CODE_PATH, is(METHOD_NOT_ALLOWED)));

        mockMvc.perform(TestTeacherIdentity.withTeacherIdentity(put(ADMIN_EXECUTIONS)))
                .andExpect(status().isMethodNotAllowed())
                .andExpect(jsonPath(CODE_PATH, is(METHOD_NOT_ALLOWED)));
    }
}
