package ar.edu.utn.frc.tup.p4.grading.adapter.controller.target;

import ar.edu.utn.frc.tup.p4.grading.adapter.PipelineTargetAdminService;
import ar.edu.utn.frc.tup.p4.grading.domain.port.CredentialResolver;
import ar.edu.utn.frc.tup.p4.shared.errors.GlobalExceptionHandler;
import ar.edu.utn.frc.tup.p4.shared.errors.ProblemFactory;
import ar.edu.utn.frc.tup.p4.shared.errors.TestProblems;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * An unexpected {@link IllegalArgumentException} raised inside the target admin
 * path is an internal bug, not a client validation failure: it must surface as
 * a 500, not be disguised as a 422 business error (issue #464).
 */
class PipelineTargetUnexpectedErrorTest {

    private static final String ADMIN_PATH = "/api/sandbox/admin/pipeline-targets";

    private final PipelineTargetAdminService adminService =
            mock(PipelineTargetAdminService.class);

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        final ProblemFactory problems = TestProblems.factory();
        mockMvc = MockMvcBuilders.standaloneSetup(new PipelineTargetAdminController(
                        adminService, mock(CredentialResolver.class)))
                .setControllerAdvice(new GlobalExceptionHandler(problems))
                .addPlaceholderValue("app.api.private-path", "/api/sandbox")
                .build();
    }

    @Test
    void unexpectedIllegalArgumentIsReportedAsInternalError() throws Exception {
        when(adminService.findAll())
                .thenThrow(new IllegalArgumentException("internal invariant bug"));

        mockMvc.perform(get(ADMIN_PATH))
                .andExpect(status().isInternalServerError())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("INTERNAL_ERROR"))
                .andExpect(jsonPath("$.detail", not(containsString("internal invariant bug"))));
    }
}
