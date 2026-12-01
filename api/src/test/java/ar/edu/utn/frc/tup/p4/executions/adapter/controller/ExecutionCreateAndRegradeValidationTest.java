package ar.edu.utn.frc.tup.p4.executions.adapter.controller;

import ar.edu.utn.frc.tup.p4.security.TestServiceIdentity;
import ar.edu.utn.frc.tup.p4.security.TestTeacherIdentity;
import ar.edu.utn.frc.tup.p4.shared.web.RequestBodySizeLimitFilter;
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
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * HTTP validation, header constraints and security role tests for {@code POST /executions}
 * and {@code POST /admin/executions/{id}/regrade}.
 */
@SpringBootTest
@ActiveProfiles("test")
@SuppressWarnings("PMD.AvoidDuplicateLiterals")
class ExecutionCreateAndRegradeValidationTest {

    private static final String CREATE_ENDPOINT = "/api/sandbox/executions";
    private static final String REGRADE_ENDPOINT = "/api/sandbox/admin/executions/{id}/regrade";
    private static final String IDEMPOTENCY_KEY = "Idempotency-Key";
    private static final String CODE_PATH = "$.code";
    private static final String VALIDATION_ERROR = "VALIDATION_ERROR";
    private static final String FORBIDDEN_CODE = "FORBIDDEN";
    private static final String UNAUTHENTICATED_CODE = "UNAUTHENTICATED";
    private static final String MISSING_KEY_CODE = "SANDBOX_MISSING_IDEMPOTENCY_KEY";
    private static final String NOT_FOUND_CODE = "SANDBOX_EXECUTION_NOT_FOUND";
    private static final String BAD_REQUEST_CODE = "BAD_REQUEST";
    private static final String METHOD_NOT_ALLOWED = "METHOD_NOT_ALLOWED";
    private static final String UNSUPPORTED_MEDIA_TYPE = "UNSUPPORTED_MEDIA_TYPE";

    private static final String VALID_PAYLOAD = """
            {
              "profile_id": "java21-junit",
              "student_id": "student-1",
              "course_id": "course-1",
              "attempt_id": "attempt-1",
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

    @Autowired
    private WebApplicationContext webApplicationContext;

    @Autowired
    private RequestBodySizeLimitFilter requestBodySizeLimitFilter;

    private MockMvc mockMvc;

    @BeforeEach
    void setUpMockMvc() {
        this.mockMvc = MockMvcBuilders.webAppContextSetup(this.webApplicationContext)
                .addFilters(this.requestBodySizeLimitFilter)
                .apply(SecurityMockMvcConfigurers.springSecurity())
                .build();
    }

    @Test
    @DisplayName("POST /executions without Idempotency-Key and without evaluation_ref responds 422")
    void createExecutionRequiresIdempotencyKeyWhenNoEvaluationRef() throws Exception {
        mockMvc.perform(TestServiceIdentity.withServiceIdentity(post(CREATE_ENDPOINT))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(VALID_PAYLOAD))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath(CODE_PATH, is(MISSING_KEY_CODE)));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "   ", "\t"})
    @DisplayName("POST /executions with blank Idempotency-Key and no evaluation_ref responds 422")
    void createExecutionRejectsBlankIdempotencyKey(final String blankKey) throws Exception {
        mockMvc.perform(TestServiceIdentity.withServiceIdentity(post(CREATE_ENDPOINT))
                        .header(IDEMPOTENCY_KEY, blankKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(VALID_PAYLOAD))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath(CODE_PATH, is(MISSING_KEY_CODE)));
    }

    @Test
    @DisplayName("POST /executions with oversized Idempotency-Key (>100 chars) responds 400 VALIDATION_ERROR")
    void createExecutionRejectsOversizedIdempotencyKey() throws Exception {
        final String oversized = "k".repeat(101);
        mockMvc.perform(TestServiceIdentity.withServiceIdentity(post(CREATE_ENDPOINT))
                        .header(IDEMPOTENCY_KEY, oversized)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(VALID_PAYLOAD))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath(CODE_PATH, is(VALIDATION_ERROR)))
                .andExpect(jsonPath("$.errors[0].field", is("Idempotency-Key")));
    }

    @Test
    @DisplayName("POST /executions rejects unsupported Content-Type with 415 UNSUPPORTED_MEDIA_TYPE")
    void createExecutionRejectsUnsupportedContentType() throws Exception {
        mockMvc.perform(TestServiceIdentity.withServiceIdentity(post(CREATE_ENDPOINT))
                        .header(IDEMPOTENCY_KEY, "key-1")
                        .contentType(MediaType.TEXT_PLAIN)
                        .content("hello plain text"))
                .andExpect(status().isUnsupportedMediaType())
                .andExpect(jsonPath(CODE_PATH, is(UNSUPPORTED_MEDIA_TYPE)));
    }

    @Test
    @DisplayName("POST /executions rejects malformed JSON with 400 BAD_REQUEST")
    void createExecutionRejectsMalformedJson() throws Exception {
        mockMvc.perform(TestServiceIdentity.withServiceIdentity(post(CREATE_ENDPOINT))
                        .header(IDEMPOTENCY_KEY, "key-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{invalid json"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath(CODE_PATH, is(BAD_REQUEST_CODE)));
    }

    @Test
    @DisplayName("POST /executions rejects oversized payload with 413 PAYLOAD_TOO_LARGE")
    void createExecutionRejectsOversizedPayload() throws Exception {
        final byte[] oversizedBytes = new byte[1_500_000];
        oversizedBytes[0] = '{';
        oversizedBytes[oversizedBytes.length - 1] = '}';

        mockMvc.perform(TestServiceIdentity.withServiceIdentity(post(CREATE_ENDPOINT))
                        .header(IDEMPOTENCY_KEY, "key-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(oversizedBytes))
                .andExpect(status().isPayloadTooLarge())
                .andExpect(jsonPath(CODE_PATH, is("PAYLOAD_TOO_LARGE")));
    }

    @Test
    @DisplayName("POST /executions security matrix: student, teacher, anonymous are forbidden")
    void createExecutionSecurityMatrix() throws Exception {
        mockMvc.perform(post(CREATE_ENDPOINT)
                        .header(IDEMPOTENCY_KEY, "key-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(VALID_PAYLOAD))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath(CODE_PATH, is(UNAUTHENTICATED_CODE)));

        mockMvc.perform(TestTeacherIdentity.withUserRoles(post(CREATE_ENDPOINT), "STUDENT")
                        .header(IDEMPOTENCY_KEY, "key-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(VALID_PAYLOAD))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath(CODE_PATH, is(FORBIDDEN_CODE)));

        mockMvc.perform(TestTeacherIdentity.withTeacherIdentity(post(CREATE_ENDPOINT))
                        .header(IDEMPOTENCY_KEY, "key-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(VALID_PAYLOAD))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath(CODE_PATH, is(FORBIDDEN_CODE)));

        mockMvc.perform(post(CREATE_ENDPOINT)
                        .header("X-Principal-Type", "service")
                        .header("X-Service-Id", "other-service")
                        .header("X-Service-Scopes", "MS")
                        .header(IDEMPOTENCY_KEY, "key-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(VALID_PAYLOAD))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath(CODE_PATH, is(FORBIDDEN_CODE)));
    }

    @Test
    @DisplayName("POST /executions rejects unsupported HTTP methods with 405 METHOD_NOT_ALLOWED")
    void createExecutionRejectsWrongMethods() throws Exception {
        mockMvc.perform(TestServiceIdentity.withServiceIdentity(put(CREATE_ENDPOINT)))
                .andExpect(status().isMethodNotAllowed())
                .andExpect(jsonPath(CODE_PATH, is(METHOD_NOT_ALLOWED)));

        mockMvc.perform(TestServiceIdentity.withServiceIdentity(delete(CREATE_ENDPOINT)))
                .andExpect(status().isMethodNotAllowed())
                .andExpect(jsonPath(CODE_PATH, is(METHOD_NOT_ALLOWED)));
    }

    @ParameterizedTest
    @ValueSource(strings = {"not-a-uuid", "12345", "null", "undefined"})
    @DisplayName("POST /admin/executions/{id}/regrade with malformed id responds 404, never 500")
    void regradeWithMalformedIdRespondsNotFound(final String malformedId) throws Exception {
        mockMvc.perform(TestTeacherIdentity.withTeacherIdentity(post(REGRADE_ENDPOINT, malformedId))
                        .header(IDEMPOTENCY_KEY, "regrade-key-1"))
                .andExpect(status().isNotFound())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath(CODE_PATH, is(NOT_FOUND_CODE)));
    }

    @Test
    @DisplayName("POST /admin/executions/{id}/regrade without Idempotency-Key responds 422")
    void regradeRequiresIdempotencyKey() throws Exception {
        final UUID id = UUID.randomUUID();
        mockMvc.perform(TestTeacherIdentity.withTeacherIdentity(post(REGRADE_ENDPOINT, id)))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath(CODE_PATH, is(MISSING_KEY_CODE)));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "   ", "\t"})
    @DisplayName("POST /admin/executions/{id}/regrade with blank Idempotency-Key responds 422")
    void regradeRejectsBlankIdempotencyKey(final String blankKey) throws Exception {
        final UUID id = UUID.randomUUID();
        mockMvc.perform(TestTeacherIdentity.withTeacherIdentity(post(REGRADE_ENDPOINT, id))
                        .header(IDEMPOTENCY_KEY, blankKey))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath(CODE_PATH, is(MISSING_KEY_CODE)));
    }

    @Test
    @DisplayName("POST /admin/executions/{id}/regrade with oversized Idempotency-Key responds 400")
    void regradeRejectsOversizedIdempotencyKey() throws Exception {
        final UUID id = UUID.randomUUID();
        final String oversized = "k".repeat(101);
        mockMvc.perform(TestTeacherIdentity.withTeacherIdentity(post(REGRADE_ENDPOINT, id))
                        .header(IDEMPOTENCY_KEY, oversized))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath(CODE_PATH, is(VALIDATION_ERROR)))
                .andExpect(jsonPath("$.errors[0].field", is("Idempotency-Key")));
    }

    @Test
    @DisplayName("POST /admin/executions/{id}/regrade rejects wrong HTTP methods with 405")
    void regradeRejectsWrongHttpMethods() throws Exception {
        final UUID id = UUID.randomUUID();
        mockMvc.perform(TestTeacherIdentity.withTeacherIdentity(get(REGRADE_ENDPOINT, id)))
                .andExpect(status().isMethodNotAllowed())
                .andExpect(jsonPath(CODE_PATH, is(METHOD_NOT_ALLOWED)));

        mockMvc.perform(TestTeacherIdentity.withTeacherIdentity(delete(REGRADE_ENDPOINT, id)))
                .andExpect(status().isMethodNotAllowed())
                .andExpect(jsonPath(CODE_PATH, is(METHOD_NOT_ALLOWED)));
    }
}
