package ar.edu.utn.frc.tup.p4.security.agent;

import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpMethod;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.web.servlet.HandlerExceptionResolver;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class AgentAuthenticationFilterTest {

    private static final String PREFIX = "/api/sandbox/public/grading-jobs";

    private final AgentAuthenticator authenticator = mock(AgentAuthenticator.class);
    private final HandlerExceptionResolver resolver = mock(HandlerExceptionResolver.class);
    private final FilterChain chain = mock(FilterChain.class);
    private final AgentAuthenticationFilter filter = new AgentAuthenticationFilter(authenticator, resolver,
            PathPatternRequestMatcher.withDefaults().matcher(PREFIX + "/**"));

    @AfterEach
    void clearContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("Si ningun handler resuelve la excepcion la respuesta es 500 y la request no continua")
    void unresolvedFailureFailsClosedWithServerError() throws Exception {
        when(authenticator.authenticate(eq("Bearer x"), any(AgentCall.class))).thenThrow(new IllegalStateException("boom"));
        when(resolver.resolveException(any(), any(), any(), any())).thenReturn(null);
        final MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request(PREFIX + "/gj_1/manifest", "Bearer x"), response, chain);

        assertThat(response.getStatus()).isEqualTo(500);
        verify(chain, never()).doFilter(any(), any());
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
    }

    @Test
    @DisplayName("Una identidad valida queda en el contexto y la request continua")
    void validIdentityIsStoredAndRequestContinues() throws Exception {
        when(authenticator.authenticate(eq("Bearer ok"), any(AgentCall.class))).thenReturn(new AgentIdentity("1", 1));
        final MockHttpServletRequest request = request(PREFIX + "/gj_1/manifest", "Bearer ok");
        final MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, chain);

        verify(chain).doFilter(request, response);
        assertThat(SecurityContextHolder.getContext().getAuthentication().getPrincipal())
                .isEqualTo(new AgentIdentity("1", 1));
    }

    @Test
    @DisplayName("Fuera del prefijo del agente el filtro no toca la request")
    void requestsOutsideTheAgentRoutesAreNotTouched() throws Exception {
        final MockHttpServletRequest request = request("/api/sandbox/public/ping", "Bearer ajeno");
        final MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, chain);

        verify(chain).doFilter(request, response);
        verifyNoInteractions(authenticator, resolver);
    }

    @Test
    @DisplayName("Una ruta que solo comparte el comienzo del prefijo no se trata como ruta del agente")
    void lookalikePrefixIsNotAnAgentRoute() throws Exception {
        final MockHttpServletRequest request = request(PREFIX + "X/otro", "Bearer ajeno");

        filter.doFilter(request, new MockHttpServletResponse(), chain);

        verifyNoInteractions(authenticator);
    }

    @Test
    @DisplayName("El filtro entrega al autenticador el jobId de la ruta y marca la ruta de reclamo")
    void deliversTheJobIdAndTheClaimFlag() throws Exception {
        final AgentAuthenticationFilter callAware = callAwareFilter();
        when(authenticator.authenticate(any(), any(AgentCall.class))).thenReturn(new AgentIdentity("1", 1));

        callAware.doFilter(request(PREFIX + "/42/manifest", "Bearer a"), new MockHttpServletResponse(), chain);
        callAware.doFilter(request(PREFIX + "/42/source.tar", "Bearer a"), new MockHttpServletResponse(), chain);
        callAware.doFilter(request(PREFIX + "/abc/manifest", "Bearer a"), new MockHttpServletResponse(), chain);

        final ArgumentCaptor<AgentCall> calls = ArgumentCaptor.forClass(AgentCall.class);
        verify(authenticator, org.mockito.Mockito.times(3)).authenticate(any(), calls.capture());
        assertThat(calls.getAllValues()).containsExactly(
                new AgentCall(42L, true), new AgentCall(42L, false), new AgentCall(null, true));
    }

    @Test
    @DisplayName("El constructor viejo entrega una llamada sin job")
    void legacyConstructorDeliversACallWithoutJob() throws Exception {
        when(authenticator.authenticate(any(), any(AgentCall.class))).thenReturn(new AgentIdentity("1", 1));

        filter.doFilter(request(PREFIX + "/42/manifest", "Bearer a"), new MockHttpServletResponse(), chain);

        verify(authenticator).authenticate("Bearer a", new AgentCall(null, false));
    }

    private AgentAuthenticationFilter callAwareFilter() {
        return new AgentAuthenticationFilter(authenticator, resolver,
                PathPatternRequestMatcher.withDefaults().matcher(PREFIX + "/**"),
                PathPatternRequestMatcher.withDefaults().matcher(PREFIX + "/{id}/**"),
                PathPatternRequestMatcher.withDefaults().matcher(HttpMethod.GET, PREFIX + "/{id}/manifest"));
    }

    private static MockHttpServletRequest request(final String uri, final String authorization) {
        final MockHttpServletRequest request = new MockHttpServletRequest("GET", uri);
        request.setServletPath(uri);
        request.addHeader("Authorization", authorization);
        return request;
    }
}
