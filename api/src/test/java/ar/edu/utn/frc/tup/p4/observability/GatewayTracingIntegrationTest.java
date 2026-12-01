package ar.edu.utn.frc.tup.p4.observability;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Import;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.WebApplicationContext;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Prueba de punta a punta (issue #105), con {@link CorrelationContextFilter}
 * cableado en la cadena real: un pedido con {@code traceparent} deja el
 * mismo trace-id en el log, un {@code X-Request-Id} válido también, y uno
 * malformado nunca llega a los logs. Usa un controller propio del test en
 * vez de una ruta de negocio, para no depender de qué controllers expone
 * la API (PR #112 mueve o borra las que había: revisión de PR #114). El
 * probe de {@code /actuator/health/liveness} prueba aparte que ese prefijo
 * queda afuera del log de acceso.
 */
@SpringBootTest
@ActiveProfiles("test")
@Import(GatewayTracingIntegrationTest.ProbeController.class)
@ExtendWith(OutputCaptureExtension.class)
class GatewayTracingIntegrationTest {

    /** traceparent con un trace-id fijo, fácil de buscar en el log. */
    private static final String TRACE_ID = "4bf92f3577b34da6a3ce929d0e0e4736";

    private static final String TRACEPARENT = "00-" + TRACE_ID + "-00f067aa0ba902b7-01";

    /** Ruta propia del test, inmune a cómo la API rutee sus controllers reales. */
    private static final String PROBE_PATH = "/observability-test/probe";

    @Autowired
    private WebApplicationContext webApplicationContext;

    @Autowired
    private CorrelationContextFilter correlationContextFilter;

    private MockMvc mockMvc;

    @BeforeEach
    void setUpMockMvcWithTheCorrelationContextFilter() {
        this.mockMvc = MockMvcBuilders.webAppContextSetup(this.webApplicationContext)
                .addFilter(correlationContextFilter)
                .build();
    }

    @Test
    void aRequestWithTraceparentLeavesTheGatewaysTraceIdInTheLogs(final CapturedOutput output) throws Exception {
        mockMvc.perform(get(PROBE_PATH).header("traceparent", TRACEPARENT))
                .andExpect(status().isOk());

        assertThat(output.getOut()).contains(TRACE_ID);
    }

    @Test
    void aValidRequestIdAppearsInTheLogs(final CapturedOutput output) throws Exception {
        final String requestId = "abc-123.DEF_456";

        mockMvc.perform(get(PROBE_PATH).header("X-Request-Id", requestId))
                .andExpect(status().isOk());

        assertThat(output.getOut()).contains(requestId);
    }

    @Test
    void aValidRequestIdWithColonsAppearsInTheLogs(final CapturedOutput output) throws Exception {
        final String requestId = "gateway:req:123.DEF_456";

        mockMvc.perform(get(PROBE_PATH).header("X-Request-Id", requestId))
                .andExpect(status().isOk());

        assertThat(output.getOut()).contains(requestId);
    }

    @Test
    void aMalformedRequestIdNeverReachesTheLogs(final CapturedOutput output) throws Exception {
        final String malformed = "has spaces/and#slashes";

        mockMvc.perform(get(PROBE_PATH).header("X-Request-Id", malformed))
                .andExpect(status().isOk());

        assertThat(output.getOut()).doesNotContain(malformed);
    }

    @Test
    void anActuatorProbeIsNeverLogged(final CapturedOutput output) throws Exception {
        mockMvc.perform(get("/actuator/health/liveness"))
                .andExpect(status().isOk());

        assertThat(output.getOut()).doesNotContain("/actuator/health/liveness ->");
    }

    /** Controller propio del test, sin relación con las rutas de negocio de la API. */
    @RestController
    static class ProbeController {

        /**
         * @return 200 sin cuerpo, solo para ejercitar la cadena de filtros
         */
        @GetMapping(PROBE_PATH)
        ResponseEntity<Void> probe() {
            return ResponseEntity.ok().build();
        }
    }
}
