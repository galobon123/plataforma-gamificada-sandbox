package ar.edu.utn.frc.tup.p4.executions.adapter.controller;

import ar.edu.utn.frc.tup.p4.security.TestServiceIdentity;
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
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.util.UUID;

import static org.hamcrest.Matchers.is;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * HTTP boundary, parameter validation and security role tests for {@code /executions} routes.
 */
@SpringBootTest
@ActiveProfiles("test")
@SuppressWarnings("PMD.AvoidDuplicateLiterals")
class ExecutionControllerValidationTest {

    private static final String EXECUTIONS_PATH = "/api/sandbox/executions";
    private static final String EXECUTION_BY_ID_PATH = "/api/sandbox/executions/{id}";
    private static final String CODE_PATH = "$.code";
    private static final String VALIDATION_ERROR = "VALIDATION_ERROR";
    private static final String FORBIDDEN_CODE = "FORBIDDEN";
    private static final String UNAUTHENTICATED_CODE = "UNAUTHENTICATED";
    private static final String NOT_FOUND_CODE = "SANDBOX_EXECUTION_NOT_FOUND";
    private static final String METHOD_NOT_ALLOWED = "METHOD_NOT_ALLOWED";
    private static final String BAD_REQUEST_CODE = "BAD_REQUEST";

    @Autowired
    private WebApplicationContext webApplicationContext;

    private MockMvc mockMvc;

    @BeforeEach
    void setUpMockMvc() {
        this.mockMvc = MockMvcBuilders.webAppContextSetup(this.webApplicationContext)
                .apply(SecurityMockMvcConfigurers.springSecurity())
                .build();
    }

    @ParameterizedTest
    @ValueSource(strings = {"not-a-uuid", "12345", "null", "undefined", "a1b2c3d4-invalid"})
    @DisplayName("GET /executions/{id} with malformed id responds 404 SANDBOX_EXECUTION_NOT_FOUND, never 500")
    void getByIdWithMalformedIdRespondsNotFound(final String malformedId) throws Exception {
        mockMvc.perform(TestServiceIdentity.withServiceIdentity(get(EXECUTION_BY_ID_PATH, malformedId)))
                .andExpect(status().isNotFound())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath(CODE_PATH, is(NOT_FOUND_CODE)));
    }

    @Test
    @DisplayName("GET /executions/{id} requires service execution scope: rejected for student, teacher, anonymous")
    void getByIdSecurityMatrix() throws Exception {
        final UUID id = UUID.randomUUID();

        mockMvc.perform(get(EXECUTION_BY_ID_PATH, id))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath(CODE_PATH, is(UNAUTHENTICATED_CODE)));

        mockMvc.perform(TestTeacherIdentity.withUserRoles(get(EXECUTION_BY_ID_PATH, id), "STUDENT"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath(CODE_PATH, is(FORBIDDEN_CODE)));

        mockMvc.perform(TestTeacherIdentity.withTeacherIdentity(get(EXECUTION_BY_ID_PATH, id)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath(CODE_PATH, is(FORBIDDEN_CODE)));

        mockMvc.perform(get(EXECUTION_BY_ID_PATH, id)
                        .header("X-Principal-Type", "service")
                        .header("X-Service-Id", "other-service")
                        .header("X-Service-Scopes", "MS"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath(CODE_PATH, is(FORBIDDEN_CODE)));
    }

    @Test
    @DisplayName("GET /executions/{id} rejects wrong HTTP methods with 405 METHOD_NOT_ALLOWED")
    void getByIdRejectsWrongHttpMethods() throws Exception {
        final UUID id = UUID.randomUUID();

        mockMvc.perform(TestServiceIdentity.withServiceIdentity(put(EXECUTION_BY_ID_PATH, id)))
                .andExpect(status().isMethodNotAllowed())
                .andExpect(jsonPath(CODE_PATH, is(METHOD_NOT_ALLOWED)));

        mockMvc.perform(TestServiceIdentity.withServiceIdentity(delete(EXECUTION_BY_ID_PATH, id)))
                .andExpect(status().isMethodNotAllowed())
                .andExpect(jsonPath(CODE_PATH, is(METHOD_NOT_ALLOWED)));

        mockMvc.perform(TestServiceIdentity.withServiceIdentity(patch(EXECUTION_BY_ID_PATH, id)))
                .andExpect(status().isMethodNotAllowed())
                .andExpect(jsonPath(CODE_PATH, is(METHOD_NOT_ALLOWED)));
    }

    @Test
    @DisplayName("GET /executions rejects missing attempt_id with 400 VALIDATION_ERROR")
    void listRejectsMissingAttemptId() throws Exception {
        mockMvc.perform(TestServiceIdentity.withServiceIdentity(get(EXECUTIONS_PATH)))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath(CODE_PATH, is(VALIDATION_ERROR)))
                .andExpect(jsonPath("$.errors[0].field", is("attempt_id")));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "   ", "\t"})
    @DisplayName("GET /executions rejects blank attempt_id with 400 VALIDATION_ERROR")
    void listRejectsBlankAttemptId(final String blankAttempt) throws Exception {
        mockMvc.perform(TestServiceIdentity.withServiceIdentity(get(EXECUTIONS_PATH).param("attempt_id", blankAttempt)))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath(CODE_PATH, is(VALIDATION_ERROR)))
                .andExpect(jsonPath("$.errors[0].field", is("attempt_id")));
    }

    @Test
    @DisplayName("GET /executions rejects oversized attempt_id (>100) with 400 VALIDATION_ERROR")
    void listRejectsOversizedAttemptId() throws Exception {
        final String oversized = "a".repeat(101);
        mockMvc.perform(TestServiceIdentity.withServiceIdentity(get(EXECUTIONS_PATH).param("attempt_id", oversized)))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath(CODE_PATH, is(VALIDATION_ERROR)))
                .andExpect(jsonPath("$.errors[0].field", is("attempt_id")));
    }

    @ParameterizedTest
    @ValueSource(strings = {"-1", "-100"})
    @DisplayName("GET /executions rejects negative page with 400 VALIDATION_ERROR")
    void listRejectsNegativePage(final String page) throws Exception {
        mockMvc.perform(TestServiceIdentity.withServiceIdentity(get(EXECUTIONS_PATH)
                        .param("attempt_id", "valid-attempt")
                        .param("page", page)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath(CODE_PATH, is(VALIDATION_ERROR)))
                .andExpect(jsonPath("$.errors[0].field", is("page")));
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "101", "-1"})
    @DisplayName("GET /executions rejects invalid size (0, 101, negative) with 400 VALIDATION_ERROR")
    void listRejectsInvalidSize(final String size) throws Exception {
        mockMvc.perform(TestServiceIdentity.withServiceIdentity(get(EXECUTIONS_PATH)
                        .param("attempt_id", "valid-attempt")
                        .param("size", size)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath(CODE_PATH, is(VALIDATION_ERROR)))
                .andExpect(jsonPath("$.errors[0].field", is("size")));
    }

    @ParameterizedTest
    @ValueSource(strings = {"abc", "2147483648"})
    @DisplayName("GET /executions rejects unparseable or overflowing pagination numbers with 400 VALIDATION_ERROR")
    void listRejectsUnparseablePagination(final String invalidNum) throws Exception {
        mockMvc.perform(TestServiceIdentity.withServiceIdentity(get(EXECUTIONS_PATH)
                        .param("attempt_id", "valid-attempt")
                        .param("page", invalidNum)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath(CODE_PATH, is(VALIDATION_ERROR)))
                .andExpect(jsonPath("$.errors[0].field", is("page")));

        mockMvc.perform(TestServiceIdentity.withServiceIdentity(get(EXECUTIONS_PATH)
                        .param("attempt_id", "valid-attempt")
                        .param("size", invalidNum)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath(CODE_PATH, is(VALIDATION_ERROR)))
                .andExpect(jsonPath("$.errors[0].field", is("size")));
    }

    @Test
    @DisplayName("GET /executions security matrix: student, teacher and anonymous are rejected")
    void listSecurityMatrix() throws Exception {
        mockMvc.perform(get(EXECUTIONS_PATH).param("attempt_id", "att-1"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath(CODE_PATH, is(UNAUTHENTICATED_CODE)));

        mockMvc.perform(TestTeacherIdentity.withUserRoles(get(EXECUTIONS_PATH).param("attempt_id", "att-1"), "STUDENT"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath(CODE_PATH, is(FORBIDDEN_CODE)));

        mockMvc.perform(TestTeacherIdentity.withTeacherIdentity(get(EXECUTIONS_PATH).param("attempt_id", "att-1")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath(CODE_PATH, is(FORBIDDEN_CODE)));

        mockMvc.perform(get(EXECUTIONS_PATH)
                        .param("attempt_id", "att-1")
                        .header("X-Principal-Type", "service")
                        .header("X-Service-Id", "worker-1")
                        .header("X-Service-Scopes", "MS"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath(CODE_PATH, is(FORBIDDEN_CODE)));
    }

    @Test
    @DisplayName("GET /executions rejects unsupported HTTP methods with 405 METHOD_NOT_ALLOWED")
    void listRejectsUnsupportedMethods() throws Exception {
        mockMvc.perform(TestServiceIdentity.withServiceIdentity(put(EXECUTIONS_PATH)))
                .andExpect(status().isMethodNotAllowed())
                .andExpect(jsonPath(CODE_PATH, is(METHOD_NOT_ALLOWED)));

        mockMvc.perform(TestServiceIdentity.withServiceIdentity(delete(EXECUTIONS_PATH)))
                .andExpect(status().isMethodNotAllowed())
                .andExpect(jsonPath(CODE_PATH, is(METHOD_NOT_ALLOWED)));
    }
    @ParameterizedTest
    @ValueSource(strings = {
            "student_id",
            "course_id",
            "attempt_id",
            "profile_id",
            "source",
            "tests"
    })
    @DisplayName("POST /executions rejects missing mandatory property with 400 VALIDATION_ERROR")
    void createExecutionRejectsMissingMandatoryProperty(final String omittedProperty) throws Exception {
        final java.util.Map<String, Object> body = new java.util.HashMap<>();
        body.put("profile_id", "java21-junit");
        body.put("student_id", "student-1");
        body.put("course_id", "course-1");
        body.put("attempt_id", "attempt-1");
        body.put("source", java.util.Map.of(
                "repo", "utn-tpi/student-repo",
                "sha", "1234567890123456789012345678901234567890"));
        body.put("tests", java.util.Map.of(
                "repo", "utn-tpi/tests-repo",
                "sha", "1234567890123456789012345678901234567890",
                "path", "tp1/grading.yml"));

        body.remove(omittedProperty);
        final String jsonWithOmission = new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsString(body);

        mockMvc.perform(TestServiceIdentity.withServiceIdentity(post(EXECUTIONS_PATH))
                        .header("Idempotency-Key", "key-missing-" + omittedProperty)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(jsonWithOmission))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath(CODE_PATH, is(VALIDATION_ERROR)));
    }

    @ParameterizedTest
    @ValueSource(strings = {"owner/..", "../repo", "owner/.", "./repo", "invalid_no_slash"})
    @DisplayName("POST /executions rejects invalid repo format or dot traversal with 400 VALIDATION_ERROR")
    void createExecutionRejectsInvalidRepo(final String repo) throws Exception {
        final String payload = """
                {
                  "profile_id": "java21-junit",
                  "student_id": "student-1",
                  "course_id": "course-1",
                  "attempt_id": "attempt-1",
                  "source": {
                    "repo": "%s",
                    "sha": "1234567890123456789012345678901234567890"
                  },
                  "tests": {
                    "repo": "utn-tpi/tests-repo",
                    "sha": "1234567890123456789012345678901234567890",
                    "path": "tp1/grading.yml"
                  }
                }
                """.formatted(repo);

        mockMvc.perform(TestServiceIdentity.withServiceIdentity(post(EXECUTIONS_PATH))
                        .header("Idempotency-Key", "key-bad-repo")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath(CODE_PATH, is(VALIDATION_ERROR)))
                .andExpect(jsonPath("$.errors[0].field", is("source.repo")));
    }

    @ParameterizedTest
    @ValueSource(strings = {"12345", "A1B2C3D4E5F60718293A4B5C6D7E8F9012345678", "123456789012345678901234567890123456789z"})
    @DisplayName("POST /executions rejects invalid sha format (non-hex or uppercase) with 400 VALIDATION_ERROR")
    void createExecutionRejectsInvalidSha(final String sha) throws Exception {
        final String payload = """
                {
                  "profile_id": "java21-junit",
                  "student_id": "student-1",
                  "course_id": "course-1",
                  "attempt_id": "attempt-1",
                  "source": {
                    "repo": "utn-tpi/student-repo",
                    "sha": "%s"
                  },
                  "tests": {
                    "repo": "utn-tpi/tests-repo",
                    "sha": "1234567890123456789012345678901234567890",
                    "path": "tp1/grading.yml"
                  }
                }
                """.formatted(sha);

        mockMvc.perform(TestServiceIdentity.withServiceIdentity(post(EXECUTIONS_PATH))
                        .header("Idempotency-Key", "key-bad-sha")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath(CODE_PATH, is(VALIDATION_ERROR)))
                .andExpect(jsonPath("$.errors[0].field", is("source.sha")));
    }

    @Test
    @DisplayName("POST /executions rejects unknown JSON property with 400 BAD_REQUEST")
    void createExecutionRejectsUnknownProperty() throws Exception {
        final String payload = """
                {
                  "profile_id": "java21-junit",
                  "student_id": "student-1",
                  "course_id": "course-1",
                  "attempt_id": "attempt-1",
                  "extra_unknown_key": "val",
                  "source": {
                    "repo": "utn-tpi/student-repo",
                    "sha": "1234567890123456789012345678901234567890"
                  },
                  "tests": {
                    "repo": "utn-tpi/tests-repo",
                    "sha": "1234567890123456789012345678901234567890",
                    "path": "tp1/grading.yml"
                  }
                }
                """;

        mockMvc.perform(TestServiceIdentity.withServiceIdentity(post(EXECUTIONS_PATH))
                        .header("Idempotency-Key", "key-unknown-prop")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath(CODE_PATH, is(BAD_REQUEST_CODE)));
    }
}
