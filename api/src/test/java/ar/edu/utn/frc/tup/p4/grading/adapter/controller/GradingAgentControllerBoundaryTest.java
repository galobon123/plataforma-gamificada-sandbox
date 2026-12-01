package ar.edu.utn.frc.tup.p4.grading.adapter.controller;

import ar.edu.utn.frc.tup.p4.shared.errors.TestProblems;
import ar.edu.utn.frc.tup.p4.grading.adapter.ReceiveGradingResult;
import ar.edu.utn.frc.tup.p4.grading.domain.JobAlreadyClaimedException;
import ar.edu.utn.frc.tup.p4.grading.domain.StaleClaimException;
import ar.edu.utn.frc.tup.p4.grading.domain.port.GradingMaterialSource;
import ar.edu.utn.frc.tup.p4.grading.usecase.ClaimGradingJob;
import ar.edu.utn.frc.tup.p4.security.agent.AgentIdentity;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.method.annotation.AuthenticationPrincipalArgumentResolver;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;
import java.util.Optional;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anySet;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Cases of {@link GradingAgentController} that {@code GradingAgentControllerTest} does not cover: an empty or
 * numeric {@code job_id} in the result payload, no echo of the run token in the stale and already-claimed
 * errors, and an empty tarball.
 */
class GradingAgentControllerBoundaryTest {

    private static final String BASE = "/api/sandbox/public/grading-jobs";

    private final ClaimGradingJob claim = mock(ClaimGradingJob.class);
    private final GradingMaterialSource material = mock(GradingMaterialSource.class);
    private final ReceiveGradingResult receive = mock(ReceiveGradingResult.class);

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(new AgentIdentity("RUN-SECRET-999", 1), null, List.of()));
        mockMvc = MockMvcBuilders.standaloneSetup(new GradingAgentController(claim, material, receive, new ResultBodyReader(1024)))
                .setControllerAdvice(new GradingAgentExceptionHandler(TestProblems.factory()))
                .setCustomArgumentResolvers(new AuthenticationPrincipalArgumentResolver())
                .addPlaceholderValue("app.api.public-path", "/api/sandbox/public")
                .build();
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Nested
    @DisplayName("Result endpoint payload boundaries and leakage prevention")
    class ResultEndpointBoundaries {

        @Test
        @DisplayName("Empty JSON object {} lacks job_id and responds 400 SANDBOX_RESULT_JOB_MISMATCH without calling usecase")
        void emptyJsonObjectLacksJobId() throws Exception {
            mockMvc.perform(post(BASE + "/42/result")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{}"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("SANDBOX_RESULT_JOB_MISMATCH"));

            verifyNoInteractions(receive);
        }

        @Test
        @DisplayName("Numeric job_id in payload is rejected with 400 SANDBOX_RESULT_JOB_MISMATCH because schema requires string job_id")
        void numericJobIdInPayloadRejected() throws Exception {
            String payload = "{\"job_id\":42,\"status\":\"COMPLETED\"}";

            mockMvc.perform(post(BASE + "/42/result")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(payload))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("SANDBOX_RESULT_JOB_MISMATCH"));

            verifyNoInteractions(receive);
        }

        @Test
        @DisplayName("StaleClaimException response never echoes agent run token or secret")
        void staleClaimNeverEchoesRunToken() throws Exception {
            org.mockito.Mockito.doThrow(new StaleClaimException("claim expired for RUN-SECRET-999"))
                    .when(receive).receive(anyLong(), anyString(), anyString());

            mockMvc.perform(post(BASE + "/42/result")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"job_id\":\"42\"}"))
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("SANDBOX_STALE_CLAIM"))
                    .andExpect(content().string(not(containsString("RUN-SECRET-999"))));
        }

        @Test
        @DisplayName("JobAlreadyClaimedException on manifest claim never echoes run secret")
        void jobAlreadyClaimedNeverEchoesRunSecret() throws Exception {
            when(claim.claim(anyLong(), anyString(), anyInt(), org.mockito.ArgumentMatchers.isNull(), anySet()))
                    .thenThrow(new JobAlreadyClaimedException(42L));

            mockMvc.perform(get(BASE + "/42/manifest"))
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("SANDBOX_JOB_ALREADY_CLAIMED"))
                    .andExpect(content().string(not(containsString("RUN-SECRET-999"))));
        }

    }

    @Nested
    @DisplayName("Tarball material delivery edge cases")
    class TarballDeliveryBoundaries {

        @Test
        @DisplayName("Tarball endpoint serves empty byte array as application/x-tar when present")
        void emptyTarballServed() throws Exception {
            byte[] empty = new byte[0];
            when(material.source(42L, "RUN-SECRET-999")).thenReturn(Optional.of(empty));

            mockMvc.perform(get(BASE + "/42/source.tar"))
                    .andExpect(status().isOk())
                    .andExpect(content().contentType("application/x-tar"))
                    .andExpect(content().bytes(empty));
        }

    }
}
