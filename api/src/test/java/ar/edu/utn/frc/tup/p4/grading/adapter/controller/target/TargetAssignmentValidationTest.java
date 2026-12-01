package ar.edu.utn.frc.tup.p4.grading.adapter.controller.target;

import ar.edu.utn.frc.tup.p4.grading.adapter.TargetAssignmentService;
import ar.edu.utn.frc.tup.p4.shared.errors.GlobalExceptionHandler;
import ar.edu.utn.frc.tup.p4.shared.errors.ProblemFactory;
import ar.edu.utn.frc.tup.p4.shared.errors.TestProblems;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.validation.beanvalidation.LocalValidatorFactoryBean;

import java.security.Principal;
import java.util.List;
import java.util.Map;

import static org.hamcrest.Matchers.is;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Body validation and alias tests
 * for {@link TargetAssignmentController} ({@code GET} and {@code PUT /grading/targets/assignment}).
 */
class TargetAssignmentValidationTest {

    private static final String ASSIGNMENT_PATH = "/api/sandbox/grading/targets/assignment";
    private static final String VALID_REPO = "utn-tpi/challenge-tests";
    private static final String VALID_PATH = "tp1/grading.yml";
    private static final String CODE_PATH = "$.code";
    private static final String VALIDATION_ERROR = "VALIDATION_ERROR";

    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    private TargetAssignmentService service;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        service = mock(TargetAssignmentService.class);
        final ProblemFactory problemFactory = TestProblems.factory();
        final TargetAssignmentController controller = new TargetAssignmentController(service, problemFactory);
        final GlobalExceptionHandler globalHandler = new GlobalExceptionHandler(problemFactory);

        final LocalValidatorFactoryBean validator = new LocalValidatorFactoryBean();
        validator.afterPropertiesSet();

        this.mockMvc = MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(globalHandler)
                .addPlaceholderValue("app.api.private-path", "/api/sandbox")
                .setValidator(validator)
                .build();
    }

    private Principal teacherPrincipal() {
        return () -> "teacher-1";
    }

    @ParameterizedTest
    @CsvSource({
            "'',            tp1/grading.yml",
            "' ',           tp1/grading.yml",
            "no_slash,      tp1/grading.yml",
            "owner/,        tp1/grading.yml",
            "/repo,         tp1/grading.yml",
            "owner//repo,   tp1/grading.yml",
            "owner/repo,    .",
            "owner/repo,    ..",
            "owner/repo,    tp1/../grading.yml",
            "owner/repo,    ./tp1/grading.yml",
            "owner/repo,    /tp1/grading.yml",
            "owner/repo,    tp1/grading.yml/"
    })
    @DisplayName("PUT /grading/targets/assignment rejects malformed tests_repo or tests_path with 400 VALIDATION_ERROR")
    void putRejectsMalformedScope(final String repo, final String path) throws Exception {
        final Map<String, Object> body = Map.of(
                "tests_repo", repo,
                "tests_path", path,
                "target_id", 1L);

        mockMvc.perform(put(ASSIGNMENT_PATH)
                        .principal(teacherPrincipal())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(OBJECT_MAPPER.writeValueAsString(body)))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath(CODE_PATH, is(VALIDATION_ERROR)));

        verify(service, never()).assign(any(), any(), any(), any());
    }

    @Test
    @DisplayName("PUT /grading/targets/assignment accepts alias pipeline_target_id")
    void putAcceptsAliasPipelineTargetId() throws Exception {
        final String payload = """
                {
                  "tests_repo": "utn-tpi/challenge-tests",
                  "tests_path": "tp1/grading.yml",
                  "pipeline_target_id": 42
                }
                """;

        final TargetAssignmentResponse response = new TargetAssignmentResponse(
                VALID_REPO, VALID_PATH, List.of(), 42L, 42L, false, null);

        when(service.assign(eq(VALID_REPO), eq(VALID_PATH), eq(42L), eq("teacher-1")))
                .thenReturn(response);

        mockMvc.perform(put(ASSIGNMENT_PATH)
                        .principal(teacherPrincipal())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isOk());

        verify(service).assign(VALID_REPO, VALID_PATH, 42L, "teacher-1");
    }
}
