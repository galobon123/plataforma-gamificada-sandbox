package ar.edu.utn.frc.tup.p4.observability;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.MDC;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.io.IOException;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@ExtendWith(OutputCaptureExtension.class)
class CorrelationContextFilterTest {

    private static final String HEADER = "X-Request-Id";

    private final CorrelationContextFilter filter = new CorrelationContextFilter();

    @Test
    void putsAValidRequestIdInTheMdcDuringTheChainAndRemovesItAfter() throws ServletException, IOException {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/ping");
        request.addHeader(HEADER, "abc-123.DEF_456");
        MockHttpServletResponse response = new MockHttpServletResponse();
        String[] seenDuringChain = new String[1];
        FilterChain chain = (req, res) -> seenDuringChain[0] = MDC.get("requestId");

        filter.doFilter(request, response, chain);

        assertThat(seenDuringChain[0]).isEqualTo("abc-123.DEF_456");
        assertThat(MDC.get("requestId")).isNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "has spaces",
        "has/slash",
        "has;semicolon",
        "tiene#hash",
        "has\rcarriage_return",
        "has\nline_feed",
        "has\r\ncrlf"
    })
    void aMalformedRequestIdIsNotPlacedInTheMdc(final String malformed) throws ServletException, IOException {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/ping");
        request.addHeader(HEADER, malformed);
        MockHttpServletResponse response = new MockHttpServletResponse();
        String[] seenDuringChain = new String[1];
        FilterChain chain = (req, res) -> seenDuringChain[0] = MDC.get("requestId");

        filter.doFilter(request, response, chain);

        assertThat(seenDuringChain[0]).isNull();
        assertThat(MDC.get("requestId")).isNull();
    }

    @Test
    void putsARequestIdWithColonsInTheMdcDuringTheChain() throws ServletException, IOException {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/ping");
        request.addHeader(HEADER, "gateway:req:123.DEF_456");
        MockHttpServletResponse response = new MockHttpServletResponse();
        String[] seenDuringChain = new String[1];
        FilterChain chain = (req, res) -> seenDuringChain[0] = MDC.get("requestId");

        filter.doFilter(request, response, chain);

        assertThat(seenDuringChain[0]).isEqualTo("gateway:req:123.DEF_456");
        assertThat(MDC.get("requestId")).isNull();
    }

    @Test
    void putsAOneHundredTwentyEightCharRequestIdInTheMdcDuringTheChain() throws ServletException, IOException {
        String id128 = "a".repeat(128);
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/ping");
        request.addHeader(HEADER, id128);
        MockHttpServletResponse response = new MockHttpServletResponse();
        String[] seenDuringChain = new String[1];
        FilterChain chain = (req, res) -> seenDuringChain[0] = MDC.get("requestId");

        filter.doFilter(request, response, chain);

        assertThat(seenDuringChain[0]).isEqualTo(id128);
        assertThat(MDC.get("requestId")).isNull();
    }

    @Test
    void aRequestIdLongerThanOneHundredTwentyEightCharsIsNotPlacedInTheMdc() throws ServletException, IOException {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/ping");
        request.addHeader(HEADER, "a".repeat(129));
        MockHttpServletResponse response = new MockHttpServletResponse();
        String[] seenDuringChain = new String[1];
        FilterChain chain = (req, res) -> seenDuringChain[0] = MDC.get("requestId");

        filter.doFilter(request, response, chain);

        assertThat(seenDuringChain[0]).isNull();
    }

    @Test
    void anAbsentRequestIdIsNotPlacedInTheMdcAndTheChainStillRuns() throws ServletException, IOException {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/ping");
        MockHttpServletResponse response = new MockHttpServletResponse();
        String[] seenDuringChain = new String[1];
        FilterChain chain = (req, res) -> seenDuringChain[0] = MDC.get("requestId");

        filter.doFilter(request, response, chain);

        assertThat(seenDuringChain[0]).isNull();
    }

    @Test
    void putsTheTraceIdOfAValidTraceparentInTheMdcDuringTheChainAndRemovesItAfter()
            throws ServletException, IOException {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/ping");
        request.addHeader("traceparent", "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01");
        MockHttpServletResponse response = new MockHttpServletResponse();
        String[] seenDuringChain = new String[1];
        FilterChain chain = (req, res) -> seenDuringChain[0] = MDC.get("traceId");

        filter.doFilter(request, response, chain);

        assertThat(seenDuringChain[0]).isEqualTo("4bf92f3577b34da6a3ce929d0e0e4736");
        assertThat(MDC.get("traceId")).isNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "not-a-traceparent",
        "00-tooshort-00f067aa0ba902b7-01",
        "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7",
        "01-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01-extra"
    })
    void aMalformedTraceparentIsNotPlacedInTheMdc(final String malformed) throws ServletException, IOException {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/ping");
        request.addHeader("traceparent", malformed);
        MockHttpServletResponse response = new MockHttpServletResponse();
        String[] seenDuringChain = new String[1];
        FilterChain chain = (req, res) -> seenDuringChain[0] = MDC.get("traceId");

        filter.doFilter(request, response, chain);

        assertThat(seenDuringChain[0]).isNull();
    }

    @Test
    void anAbsentTraceparentIsNotPlacedInTheMdcAndTheChainStillRuns() throws ServletException, IOException {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/ping");
        MockHttpServletResponse response = new MockHttpServletResponse();
        String[] seenDuringChain = new String[1];
        FilterChain chain = (req, res) -> seenDuringChain[0] = MDC.get("traceId");

        filter.doFilter(request, response, chain);

        assertThat(seenDuringChain[0]).isNull();
    }

    @Test
    void theMdcIsClearedEvenWhenTheChainThrows() throws IOException {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/ping");
        request.addHeader(HEADER, "valid-id");
        request.addHeader("traceparent", "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01");
        MockHttpServletResponse response = new MockHttpServletResponse();
        FilterChain chain = (req, res) -> {
            throw new IOException("chain failure");
        };

        try {
            filter.doFilter(request, response, chain);
        } catch (ServletException | IOException expected) {
            // el chain simulado falla a propósito; lo que importa es la limpieza del MDC
        }

        assertThat(MDC.get("requestId")).isNull();
        assertThat(MDC.get("traceId")).isNull();
        assertThat(MDC.get("spanId")).isNull();
    }

    @Test
    void putsTheParentIdOfAValidTraceparentInTheMdcAsSpanId() throws ServletException, IOException {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/ping");
        request.addHeader("traceparent", "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01");
        MockHttpServletResponse response = new MockHttpServletResponse();
        String[] seenDuringChain = new String[1];
        FilterChain chain = (req, res) -> seenDuringChain[0] = MDC.get("spanId");

        filter.doFilter(request, response, chain);

        assertThat(seenDuringChain[0]).isEqualTo("00f067aa0ba902b7");
        assertThat(MDC.get("spanId")).isNull();
    }

    @Test
    void aTraceparentWithUppercaseHexIsAcceptedAndNormalizedToLowercase() throws ServletException, IOException {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/ping");
        request.addHeader("traceparent", "00-4BF92F3577B34DA6A3CE929D0E0E4736-00F067AA0BA902B7-01");
        MockHttpServletResponse response = new MockHttpServletResponse();
        String[] seenTraceId = new String[1];
        String[] seenSpanId = new String[1];
        FilterChain chain = (req, res) -> {
            seenTraceId[0] = MDC.get("traceId");
            seenSpanId[0] = MDC.get("spanId");
        };

        filter.doFilter(request, response, chain);

        assertThat(seenTraceId[0]).isEqualTo("4bf92f3577b34da6a3ce929d0e0e4736");
        assertThat(seenSpanId[0]).isEqualTo("00f067aa0ba902b7");
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "00-00000000000000000000000000000000-00f067aa0ba902b7-01",
        "00-4bf92f3577b34da6a3ce929d0e0e4736-0000000000000000-01",
        "ff-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01",
        "FF-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01"
    })
    void aTraceparentWithAReservedValueIsNotPlacedInTheMdc(final String reserved)
            throws ServletException, IOException {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/ping");
        request.addHeader("traceparent", reserved);
        MockHttpServletResponse response = new MockHttpServletResponse();
        String[] seenTraceId = new String[1];
        FilterChain chain = (req, res) -> seenTraceId[0] = MDC.get("traceId");

        filter.doFilter(request, response, chain);

        assertThat(seenTraceId[0]).isNull();
    }

    @Test
    void logsFiveHundredAndRethrowsWhenTheChainFailsWithAnUnhandledException(final CapturedOutput output) {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/boom");
        MockHttpServletResponse response = new MockHttpServletResponse();
        FilterChain chain = (req, res) -> {
            throw new IllegalStateException("bug del controller");
        };

        assertThatThrownBy(() -> filter.doFilter(request, response, chain))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("bug del controller");

        assertThat(output.getOut()).contains("GET /boom -> 500");
        assertThat(MDC.get("requestId")).isNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {"/actuator/health", "/actuator/health/liveness", "/actuator/prometheus"})
    void shouldNotFilterIsTrueForActuatorPaths(final String actuatorPath) throws ServletException {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", actuatorPath);

        assertThat(filter.shouldNotFilter(request)).isTrue();
    }

    @Test
    void shouldNotFilterIsFalseForABusinessPath() throws ServletException {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/executions");

        assertThat(filter.shouldNotFilter(request)).isFalse();
    }
}
