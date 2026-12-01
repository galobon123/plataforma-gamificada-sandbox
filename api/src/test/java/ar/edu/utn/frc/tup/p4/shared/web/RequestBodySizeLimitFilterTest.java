package ar.edu.utn.frc.tup.p4.shared.web;

import ar.edu.utn.frc.tup.p4.shared.errors.ProblemResponseWriter;
import ar.edu.utn.frc.tup.p4.shared.errors.TestProblems;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletRequest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.io.IOException;
import java.io.InputStream;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Issue #326: the API caps the body of its own routes before Jackson reads it.
 */
class RequestBodySizeLimitFilterTest {

    private static final int MAX = 16;
    private static final String PRIVATE = "/api/sandbox";
    private static final String PUBLIC = "/api/sandbox/public";
    private static final String DRY_RUN = PRIVATE + "/executions/dry-run";

    private final ObjectMapper objectMapper = new ObjectMapper();

    private final RequestBodySizeLimitFilter filter = new RequestBodySizeLimitFilter(MAX, PRIVATE, PUBLIC,
            new ProblemResponseWriter(objectMapper, TestProblems.factory()), TestProblems.factory());

    @Test
    @DisplayName("Un Content-Length sobre el tope responde 413 PAYLOAD_TOO_LARGE sin llamar a la cadena")
    void rejectsADeclaredLengthOverTheCapWithoutCallingTheChain() throws Exception {
        final MockHttpServletRequest request = post(DRY_RUN, new byte[MAX + 1]);
        final MockHttpServletResponse response = new MockHttpServletResponse();
        final AtomicBoolean called = new AtomicBoolean();

        filter.doFilter(request, response, (req, res) -> called.set(true));

        assertThat(called).isFalse();
        assertThat(response.getStatus()).isEqualTo(413);
        assertThat(response.getContentType()).isEqualTo(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        final JsonNode body = objectMapper.readTree(response.getContentAsString());
        assertThat(body.get("code").asText()).isEqualTo("PAYLOAD_TOO_LARGE");
        assertThat(body.get("params").get("max").asInt()).isEqualTo(MAX);
    }

    @Test
    @DisplayName("Un body justo en el tope pasa entero a la cadena")
    void passesABodyAtTheCap() throws Exception {
        final MockHttpServletRequest request = post(DRY_RUN, new byte[MAX]);
        final MockHttpServletResponse response = new MockHttpServletResponse();
        final byte[][] read = new byte[1][];

        filter.doFilter(request, response, (req, res) -> read[0] = req.getInputStream().readAllBytes());

        assertThat(read[0]).hasSize(MAX);
        assertThat(response.getStatus()).isEqualTo(200);
    }

    @Test
    @DisplayName("Sin Content-Length, leer mas alla del tope falla con RequestBodyTooLargeException")
    void cutsABodyWithoutDeclaredLengthOnceItPassesTheCap() {
        final MockHttpServletRequest request = chunked(DRY_RUN, new byte[MAX + 1]);

        assertThatThrownBy(() -> filter.doFilter(request, new MockHttpServletResponse(),
                (req, res) -> drain(req)))
                .isInstanceOf(RequestBodyTooLargeException.class)
                .satisfies(ex -> assertThat(((RequestBodyTooLargeException) ex).getMaxBytes()).isEqualTo((long) MAX));
    }

    @Test
    @DisplayName("Sin Content-Length, un body dentro del tope se lee entero")
    void readsABodyWithoutDeclaredLengthWithinTheCap() throws Exception {
        final MockHttpServletRequest request = chunked(DRY_RUN, new byte[MAX]);
        final int[] total = new int[1];

        filter.doFilter(request, new MockHttpServletResponse(), (req, res) -> total[0] = drain(req));

        assertThat(total[0]).isEqualTo(MAX);
    }

    @Test
    @DisplayName("Las rutas publicas del agente quedan afuera: tienen su propio tope (HU-3.1-T5)")
    void leavesThePublicAgentRoutesAlone() throws Exception {
        final MockHttpServletRequest request = post(PUBLIC + "/grading-jobs/1/result", new byte[MAX + 1]);
        final AtomicBoolean called = new AtomicBoolean();

        filter.doFilter(request, new MockHttpServletResponse(), chainThatSets(called));

        assertThat(called).isTrue();
    }

    @Test
    @DisplayName("Una ruta fuera del prefijo de la API queda afuera")
    void leavesRoutesOutsideTheApiAlone() throws Exception {
        final MockHttpServletRequest request = post("/actuator/health", new byte[MAX + 1]);
        final AtomicBoolean called = new AtomicBoolean();

        filter.doFilter(request, new MockHttpServletResponse(), chainThatSets(called));

        assertThat(called).isTrue();
    }

    @Test
    @DisplayName("Un prefijo que solo comparte el comienzo no cuenta como ruta de la API")
    void doesNotMatchAPathThatOnlySharesThePrefix() throws Exception {
        final MockHttpServletRequest request = post("/api/sandboxed/x", new byte[MAX + 1]);
        final AtomicBoolean called = new AtomicBoolean();

        filter.doFilter(request, new MockHttpServletResponse(), chainThatSets(called));

        assertThat(called).isTrue();
    }

    @Test
    @DisplayName("Un tope no positivo no arranca")
    void rejectsANonPositiveCap() {
        assertThatThrownBy(() -> new RequestBodySizeLimitFilter(0, PRIVATE, PUBLIC,
                new ProblemResponseWriter(objectMapper, TestProblems.factory()), TestProblems.factory()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("app.api.max-request-body-bytes");
    }

    private static MockHttpServletRequest post(final String uri, final byte[] body) {
        final MockHttpServletRequest request = new MockHttpServletRequest("POST", uri);
        request.setContentType(MediaType.APPLICATION_JSON_VALUE);
        request.setContent(body);
        return request;
    }

    /** A request whose body arrives without a Content-Length, as a chunked one. */
    private static MockHttpServletRequest chunked(final String uri, final byte[] body) {
        final MockHttpServletRequest request = new MockHttpServletRequest("POST", uri) {
            @Override
            public long getContentLengthLong() {
                return -1;
            }

            @Override
            public int getContentLength() {
                return -1;
            }
        };
        request.setContentType(MediaType.APPLICATION_JSON_VALUE);
        request.setContent(body);
        return request;
    }

    private static int drain(final ServletRequest request) throws IOException {
        final InputStream in = request.getInputStream();
        int total = 0;
        final byte[] buffer = new byte[5];
        int n;
        while ((n = in.read(buffer)) != -1) {
            total += n;
        }
        return total;
    }

    private static FilterChain chainThatSets(final AtomicBoolean called) {
        return (req, res) -> called.set(true);
    }
}
