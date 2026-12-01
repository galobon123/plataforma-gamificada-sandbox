package ar.edu.utn.frc.tup.p4.executions.adapter.controller;

import ar.edu.utn.frc.tup.p4.authz.OrganizationContext;
import ar.edu.utn.frc.tup.p4.executions.domain.port.GradingJobLookup;
import ar.edu.utn.frc.tup.p4.shared.errors.GlobalExceptionHandler;
import ar.edu.utn.frc.tup.p4.shared.errors.ProblemFactory;
import ar.edu.utn.frc.tup.p4.shared.errors.TestProblems;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.UUID;

import static org.hamcrest.Matchers.is;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Parameter validation, boundary values, error response contracts and HTTP method checks
 * for {@link ExecutionEvidenceController} ({@code GET /executions/{id}/evidence}).
 */
class ExecutionEvidenceValidationTest {

    private static final String EVIDENCE_PATH = "/api/sandbox/executions/{id}/evidence";
    private static final String CODE_PATH = "$.code";
    private static final String NOT_FOUND_CODE = "SANDBOX_EXECUTION_NOT_FOUND";
    private static final String METHOD_NOT_ALLOWED = "METHOD_NOT_ALLOWED";

    private GradingJobLookup jobLookup;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        jobLookup = mock(GradingJobLookup.class);
        final GetExecutionEvidenceQuery query = new GetExecutionEvidenceQuery(jobLookup, mock(OrganizationContext.class));
        final ExecutionEvidenceController controller = new ExecutionEvidenceController(query);
        final ProblemFactory problemFactory = TestProblems.factory();
        final GlobalExceptionHandler globalHandler = new GlobalExceptionHandler(problemFactory);

        this.mockMvc = MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(globalHandler)
                .addPlaceholderValue("app.api.private-path", "/api/sandbox")
                .build();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "not-a-uuid",
            "123",
            "4f0c7a52-9b21-4d3e-8c7a",
            "4f0c7a52-9b21-4d3e-8c7a-9b8c7d6e5f4g",
            "4f0c7a52-9b21-4d3e-8c7a-9b8c7d6e5f4a-extra",
            "   ",
            "null",
            "undefined",
    })
    @DisplayName("GET /executions/{id}/evidence with malformed UUID responds 404 SANDBOX_EXECUTION_NOT_FOUND, never 500")
    void getWithMalformedIdRespondsNotFound(final String malformedId) throws Exception {
        mockMvc.perform(get(EVIDENCE_PATH, malformedId))
                .andExpect(status().isNotFound())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath(CODE_PATH, is(NOT_FOUND_CODE)))
                .andExpect(jsonPath("$.params.executionId", is(malformedId)))
                .andExpect(jsonPath("$.detail", is("No execution exists with that identifier.")));

        verify(jobLookup, never()).findByExecutionId(any(), any());
    }

    @Test
    @DisplayName("GET /executions/../etc/passwd/evidence is treated as unmapped route and responds 404 ROUTE_NOT_FOUND")
    void getWithPathTraversalRespondsRouteNotFound() throws Exception {
        mockMvc.perform(get(EVIDENCE_PATH, "../etc/passwd"))
                .andExpect(status().isNotFound())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath(CODE_PATH, is("ROUTE_NOT_FOUND")));
    }

}
