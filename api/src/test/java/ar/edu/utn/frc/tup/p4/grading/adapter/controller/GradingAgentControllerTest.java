package ar.edu.utn.frc.tup.p4.grading.adapter.controller;

import ar.edu.utn.frc.tup.p4.shared.errors.TestProblems;
import ar.edu.utn.frc.tup.p4.grading.adapter.ReceiveGradingResult;
import ar.edu.utn.frc.tup.p4.grading.domain.JobAlreadyClaimedException;
import ar.edu.utn.frc.tup.p4.grading.domain.StaleClaimException;
import ar.edu.utn.frc.tup.p4.grading.domain.config.GradingParseException;
import ar.edu.utn.frc.tup.p4.grading.domain.composition.ClaimDecision;
import ar.edu.utn.frc.tup.p4.grading.domain.composition.ManifestVersionRefusedException;
import ar.edu.utn.frc.tup.p4.grading.domain.manifest.GradingJobNotFoundException;
import ar.edu.utn.frc.tup.p4.grading.domain.manifest.GradingManifest;
import ar.edu.utn.frc.tup.p4.grading.domain.manifest.ManifestLimits;
import ar.edu.utn.frc.tup.p4.grading.domain.manifest.ManifestMaterial;
import ar.edu.utn.frc.tup.p4.grading.domain.manifest.RunnerSpec;
import ar.edu.utn.frc.tup.p4.grading.domain.manifest.ManifestSuite;
import ar.edu.utn.frc.tup.p4.grading.domain.port.GradingMaterialSource;
import ar.edu.utn.frc.tup.p4.grading.usecase.ClaimGradingJob;
import ar.edu.utn.frc.tup.p4.security.agent.AgentIdentity;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.method.annotation.AuthenticationPrincipalArgumentResolver;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anySet;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doThrow;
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
 * Web slice of the four agent routes (HU-3.1-T2): use case and ports mocked,
 * identity taken from the SecurityContext principal.
 */
class GradingAgentControllerTest {

    private static final String BASE = "/api/sandbox/public/grading-jobs";

    private final ClaimGradingJob claim = mock(ClaimGradingJob.class);

    private final GradingMaterialSource material = mock(GradingMaterialSource.class);

    private final ReceiveGradingResult receive = mock(ReceiveGradingResult.class);

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(new AgentIdentity("RUN-A", 2), null, List.of()));
        mockMvc = MockMvcBuilders.standaloneSetup(new GradingAgentController(claim, material, receive, new ResultBodyReader(4096)))
                .setControllerAdvice(new GradingAgentExceptionHandler(TestProblems.factory()))
                .setCustomArgumentResolvers(new AuthenticationPrincipalArgumentResolver())
                .addPlaceholderValue("app.api.public-path", "/api/sandbox/public")
                .build();
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("GET manifest reclama con la identidad del principal y responde JSON snake_case")
    void manifestClaimsWithPrincipal() throws Exception {
        final GradingManifest manifest = manifest();
        when(claim.claim(7L, "RUN-A", 2, null, Set.of())).thenReturn(manifest);

        mockMvc.perform(get(BASE + "/7/manifest").accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.schema_version").value(1))
                .andExpect(jsonPath("$.job_id").value("7"))
                .andExpect(jsonPath("$.runner.limits.memory_mb").value(512))
                .andExpect(jsonPath("$.runner.limits.max_tarball_bytes").value(10_485_760L));
        verify(claim).claim(7L, "RUN-A", 2, null, Set.of());
    }

    @Test
    @DisplayName("GET manifest pasa el anuncio X-Agent-Capabilities al caso de uso")
    void manifestForwardsTheCapabilityAnnouncement() throws Exception {
        when(claim.claim(7L, "RUN-A", 2, null, Set.of(2))).thenReturn(manifest());

        mockMvc.perform(get(BASE + "/7/manifest").header("X-Agent-Capabilities", "composition-v2"))
                .andExpect(status().isOk());
        verify(claim).claim(7L, "RUN-A", 2, null, Set.of(2));
    }

    @Test
    @DisplayName("GET manifest de version no soportada responde 409 SANDBOX_MANIFEST_VERSION_UNSUPPORTED")
    void manifestVersionRefused() throws Exception {
        when(claim.claim(anyLong(), anyString(), anyInt(), isNull(), anySet()))
                .thenThrow(new ManifestVersionRefusedException(ClaimDecision.REFUSE_AGENT_UNSUPPORTED));

        mockMvc.perform(get(BASE + "/7/manifest"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("SANDBOX_MANIFEST_VERSION_UNSUPPORTED"))
                .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("RUN-"))));
    }

    @Test
    @DisplayName("GET manifest de una corrida ajena responde 409 SANDBOX_JOB_ALREADY_CLAIMED sin run id")
    void manifestConflict() throws Exception {
        when(claim.claim(anyLong(), anyString(), anyInt(), isNull(), anySet()))
                .thenThrow(new JobAlreadyClaimedException(7L));

        mockMvc.perform(get(BASE + "/7/manifest"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("SANDBOX_JOB_ALREADY_CLAIMED"))
                .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("RUN-"))));
    }

    @Test
    @DisplayName("GET manifest de un job inexistente responde 404 SANDBOX_GRADING_JOB_NOT_FOUND")
    void manifestNotFound() throws Exception {
        when(claim.claim(anyLong(), anyString(), anyInt(), isNull(), anySet()))
                .thenThrow(new GradingJobNotFoundException(7L));

        mockMvc.perform(get(BASE + "/7/manifest"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("SANDBOX_GRADING_JOB_NOT_FOUND"));
    }

    @Test
    @DisplayName("GET source.tar sirve los bytes como application/x-tar aunque el agente pida JSON")
    void sourceTar() throws Exception {
        final byte[] bytes = {1, 2, 3};
        when(material.source(7L, "RUN-A")).thenReturn(Optional.of(bytes));

        mockMvc.perform(get(BASE + "/7/source.tar").accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(content().contentType("application/x-tar"))
                .andExpect(content().bytes(bytes));
        verify(material).source(7L, "RUN-A");
    }

    @Test
    @DisplayName("GET tests.tar sirve los bytes como application/x-tar")
    void testsTar() throws Exception {
        final byte[] bytes = {9, 8};
        when(material.tests(7L, "RUN-A")).thenReturn(Optional.of(bytes));

        mockMvc.perform(get(BASE + "/7/tests.tar"))
                .andExpect(status().isOk())
                .andExpect(content().contentType("application/x-tar"))
                .andExpect(content().bytes(bytes));
        verify(material).tests(7L, "RUN-A");
    }

    @Test
    @DisplayName("GET source.tar y tests.tar sin bytes (otra corrida, sin reclamo, ajeno) responden 404 sin revelar nada")
    void tarballMissing() throws Exception {
        when(material.source(7L, "RUN-A")).thenReturn(Optional.empty());
        when(material.tests(7L, "RUN-A")).thenReturn(Optional.empty());

        mockMvc.perform(get(BASE + "/7/source.tar"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("SANDBOX_GRADING_JOB_NOT_FOUND"))
                .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("RUN-"))));
        mockMvc.perform(get(BASE + "/7/tests.tar"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("SANDBOX_GRADING_JOB_NOT_FOUND"));
    }

    @Test
    @DisplayName("POST result delega con el id de la ruta, el run del principal y el body intacto; responde 204")
    void resultDelegates() throws Exception {
        final String body = "{\"job_id\":\"7\",\"status\":\"OK\"}";

        mockMvc.perform(post(BASE + "/7/result").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isNoContent())
                .andExpect(content().string(""));
        verify(receive).receive(eq(7L), eq("RUN-A"), eq(body));
    }

    @Test
    @DisplayName("POST result de una corrida ajena responde 409 SANDBOX_STALE_CLAIM")
    void resultStale() throws Exception {
        Mockito.doThrow(new StaleClaimException("not running for run RUN-A"))
                .when(receive).receive(anyLong(), anyString(), anyString());

        mockMvc.perform(post(BASE + "/7/result").contentType(MediaType.APPLICATION_JSON).content("{\"job_id\":\"7\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("SANDBOX_STALE_CLAIM"));
    }

    @Test
    @DisplayName("POST result sin Content-Length responde 400 SANDBOX_RESULT_LENGTH_REQUIRED sin llamar al caso de uso")
    void noContent400LengthRequired() throws Exception {
        mockMvc.perform(post(BASE + "/7/result").contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("SANDBOX_RESULT_LENGTH_REQUIRED"));
        verifyNoInteractions(receive);
    }

    @Test
    @DisplayName("POST result de mas de 4096 bytes responde 413 SANDBOX_RESULT_TOO_LARGE sin llamar al caso de uso")
    void over4096Is413() throws Exception {
        mockMvc.perform(post(BASE + "/7/result").contentType(MediaType.APPLICATION_JSON).content("x".repeat(4097)))
                .andExpect(status().isPayloadTooLarge())
                .andExpect(jsonPath("$.code").value("SANDBOX_RESULT_TOO_LARGE"));
        verifyNoInteractions(receive);
    }

    @Test
    @DisplayName("POST result que no es JSON responde 400 SANDBOX_RESULT_INVALID sin llamar al caso de uso")
    void notJson400() throws Exception {
        mockMvc.perform(post(BASE + "/7/result").contentType(MediaType.APPLICATION_JSON).content("not json"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("SANDBOX_RESULT_INVALID"))
                .andExpect(content().string(
                        org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("not json"))));
        verifyNoInteractions(receive);
    }

    @Test
    @DisplayName("POST result con job_id distinto al de la ruta responde 400 SANDBOX_RESULT_JOB_MISMATCH sin llamar al caso de uso")
    void jobIdMismatch400() throws Exception {
        mockMvc.perform(post(BASE + "/7/result").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"job_id\":\"8\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("SANDBOX_RESULT_JOB_MISMATCH"))
                .andExpect(content().string(
                        org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("\"8\""))));
        verifyNoInteractions(receive);
    }

    @Test
    @DisplayName("POST result cuando la configuracion guardada no se puede leer responde 500 SANDBOX_STORED_CONFIG_UNREADABLE")
    void resultStoredConfigUnreadableIs500() throws Exception {
        doThrow(new GradingParseException("unreadable config"))
                .when(receive).receive(eq(7L), eq("RUN-A"), anyString());

        mockMvc.perform(post(BASE + "/7/result").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"job_id\":\"7\",\"status\":\"COMPLETED\"}"))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.code").value("SANDBOX_STORED_CONFIG_UNREADABLE"))
                .andExpect(jsonPath("$.detail").value("The grading job configuration cannot be read."))
                .andExpect(jsonPath("$.params.jobId").value(7));
    }

    @Test
    @DisplayName("Un id no numerico responde 404 sin tocar ningun colaborador")
    void nonNumericId() throws Exception {
        mockMvc.perform(get(BASE + "/abc/manifest")).andExpect(status().isNotFound());
        mockMvc.perform(get(BASE + "/abc/source.tar")).andExpect(status().isNotFound());

        verifyNoInteractions(claim, material, receive);
    }

    private static GradingManifest manifest() {
        return new GradingManifest("7",
                new RunnerSpec("img@sha256:" + "a".repeat(64),
                        new ManifestLimits(new BigDecimal("1.0"), 512, 256, 600, 1_048_576, 10_485_760L)),
                new ManifestMaterial("/grading-jobs/7/source.tar", "/grading-jobs/7/tests.tar", "src/test"),
                List.of(new ManifestSuite("unit", List.of("A"), null, 60)),
                "/grading-jobs/7/result");
    }
}
