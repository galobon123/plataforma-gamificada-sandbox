package ar.edu.utn.frc.tup.p4.security.agent;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.web.servlet.HandlerExceptionResolver;
import org.springframework.web.servlet.ModelAndView;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class AgentRateLimitFilterTest {

    private static final String PREFIX = "/api/sandbox/public/grading-jobs";
    private static final int MAX = 2;

    private final HandlerExceptionResolver resolver = mock(HandlerExceptionResolver.class);
    private final FilterChain chain = mock(FilterChain.class);
    private final AgentRateLimiter limiter = new AgentRateLimiter(MAX, Duration.ofSeconds(60),
            Clock.fixed(Instant.parse("2026-10-11T12:00:00Z"), ZoneOffset.UTC));
    private final MeterRegistry meterRegistry = new SimpleMeterRegistry();
    private final AgentSecurityMetrics metrics = new AgentSecurityMetrics(meterRegistry);
    private final AgentRateLimitFilter filter = new AgentRateLimitFilter(limiter, resolver,
            PathPatternRequestMatcher.withDefaults().matcher(PREFIX + "/{id}/**"), metrics);

    @AfterEach
    void clearContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("Un agente autenticado dentro del tope sigue de largo")
    void authenticatedRequestWithinTheLimitContinues() throws Exception {
        authenticateAgent();
        final MockHttpServletRequest request = request(PREFIX + "/7/manifest");
        final MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, chain);

        verify(chain).doFilter(request, response);
        verifyNoInteractions(resolver);
        assertThat(meterRegistry.get(AgentSecurityMetrics.RATE_LIMITED).counter().count()).isEqualTo(0.0);
    }

    @Test
    @DisplayName("El pedido que supera el tope del job no continua y se resuelve como RATE_LIMITED con Retry-After")
    void requestOverTheLimitIsRejected() throws Exception {
        authenticateAgent();
        when(resolver.resolveException(any(), any(), isNull(), any())).thenReturn(new ModelAndView());
        sendTimes(MAX, PREFIX + "/7/manifest");
        final MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request(PREFIX + "/7/result"), response, chain);

        final ArgumentCaptor<Exception> failure = ArgumentCaptor.forClass(Exception.class);
        verify(resolver).resolveException(any(), eq(response), isNull(), failure.capture());
        assertThat(failure.getValue()).isInstanceOfSatisfying(AgentRateLimitedException.class,
                ex -> assertThat(ex.getRetryAfterSeconds()).isEqualTo(60));
        verify(chain, times(MAX)).doFilter(any(), any());
    }

    @Test
    @DisplayName("Superar el tope incrementa la metrica security.agent.rate_limited")
    void requestOverTheLimitIncrementsRateLimitedMetric() throws Exception {
        authenticateAgent();
        when(resolver.resolveException(any(), any(), isNull(), any())).thenReturn(new ModelAndView());
        sendTimes(MAX, PREFIX + "/7/manifest");

        assertThat(meterRegistry.get(AgentSecurityMetrics.RATE_LIMITED).counter().count()).isEqualTo(0.0);

        filter.doFilter(request(PREFIX + "/7/result"), new MockHttpServletResponse(), chain);

        assertThat(meterRegistry.get(AgentSecurityMetrics.RATE_LIMITED).counter().count()).isEqualTo(1.0);
    }

    @Test
    @DisplayName("Si ningun handler resuelve el rechazo igual responde 429 con Retry-After")
    void unresolvedRejectionStillAnswersTooManyRequests() throws Exception {
        authenticateAgent();
        sendTimes(MAX, PREFIX + "/7/manifest");
        final MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request(PREFIX + "/7/manifest"), response, chain);

        assertThat(response.getStatus()).isEqualTo(429);
        assertThat(response.getHeader("Retry-After")).isEqualTo("60");
        assertThat(meterRegistry.get(AgentSecurityMetrics.RATE_LIMITED).counter().count()).isEqualTo(1.0);
    }

    @Test
    @DisplayName("Un pedido sin autenticar no consume cupo del job")
    void unauthenticatedRequestsDoNotConsumeTheJobQuota() throws Exception {
        sendTimes(MAX + 3, PREFIX + "/7/manifest");
        authenticateAgent();
        final MockHttpServletRequest request = request(PREFIX + "/7/manifest");
        final MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, chain);

        verify(chain).doFilter(request, response);
        verifyNoInteractions(resolver);
        assertThat(meterRegistry.get(AgentSecurityMetrics.RATE_LIMITED).counter().count()).isEqualTo(0.0);
    }

    @Test
    @DisplayName("Un id no numerico no se cuenta y sigue de largo para que el controller responda 404")
    void nonNumericIdIsNotCounted() throws Exception {
        authenticateAgent();
        sendTimes(MAX + 3, PREFIX + "/gj_1/manifest");

        verify(chain, times(MAX + 3)).doFilter(any(), any());
        verifyNoInteractions(resolver);
        assertThat(meterRegistry.get(AgentSecurityMetrics.RATE_LIMITED).counter().count()).isEqualTo(0.0);
    }

    @Test
    @DisplayName("Fuera de las rutas de un job el filtro no toca la request")
    void requestsOutsideTheJobRoutesAreNotTouched() throws Exception {
        authenticateAgent();
        sendTimes(MAX + 3, "/api/sandbox/public/ping");

        verify(chain, times(MAX + 3)).doFilter(any(), any());
        verifyNoInteractions(resolver);
        assertThat(meterRegistry.get(AgentSecurityMetrics.RATE_LIMITED).counter().count()).isEqualTo(0.0);
    }

    private void sendTimes(final int times, final String uri) throws Exception {
        for (int i = 0; i < times; i++) {
            filter.doFilter(request(uri), new MockHttpServletResponse(), chain);
        }
    }

    private static void authenticateAgent() {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                new AgentIdentity("1", 1), null,
                List.of(new SimpleGrantedAuthority(AgentAuthenticationFilter.AGENT_AUTHORITY))));
    }

    private static MockHttpServletRequest request(final String uri) {
        final MockHttpServletRequest request = new MockHttpServletRequest("GET", uri);
        request.setRequestURI(uri);
        return request;
    }
}
