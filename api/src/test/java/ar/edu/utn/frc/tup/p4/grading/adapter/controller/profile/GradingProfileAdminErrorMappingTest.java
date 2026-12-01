package ar.edu.utn.frc.tup.p4.grading.adapter.controller.profile;

import ar.edu.utn.frc.tup.p4.grading.adapter.GradingProfileAdminService;
import ar.edu.utn.frc.tup.p4.grading.domain.profile.ProfileInvariantException;
import ar.edu.utn.frc.tup.p4.shared.errors.GlobalExceptionHandler;
import ar.edu.utn.frc.tup.p4.shared.errors.ProblemFactory;
import ar.edu.utn.frc.tup.p4.shared.errors.TestProblems;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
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

/** Tests the HTTP distinction between profile invariants and unexpected failures. */
class GradingProfileAdminErrorMappingTest {

    private static final String ADMIN_PATH = "/api/sandbox/admin/grading/profiles";

    private final GradingProfileAdminService service = mock(GradingProfileAdminService.class);

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        ProblemFactory problems = TestProblems.factory();
        mockMvc = MockMvcBuilders.standaloneSetup(new GradingProfileAdminController(service, problems))
                .setControllerAdvice(new GlobalExceptionHandler(problems))
                .addPlaceholderValue("app.api.private-path", "/api/sandbox")
                .build();
    }

    @Test
    void anInternalIllegalArgumentExceptionIsNotReportedAsAnInvalidProfile() throws Exception {
        when(service.findAll()).thenThrow(new IllegalArgumentException("cpus internal adapter failure"));

        mockMvc.perform(get(ADMIN_PATH))
                .andExpect(status().isInternalServerError())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("INTERNAL_ERROR"))
                .andExpect(jsonPath("$.params.field").doesNotExist())
                .andExpect(jsonPath("$.detail", not(containsString("internal adapter failure"))));
    }

    @ParameterizedTest
    @ValueSource(strings = {"CPU quota must be positive", "Quota rejected by the profile invariant"})
    void thePublicFieldDoesNotDependOnTheMessageWording(final String message) throws Exception {
        when(service.findAll()).thenThrow(new ProfileInvariantException("cpus", message));

        mockMvc.perform(get(ADMIN_PATH))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("SANDBOX_PROFILE_INVALID"))
                .andExpect(jsonPath("$.params.field").value("cpus"))
                .andExpect(jsonPath("$.detail").value(message));
    }
}
