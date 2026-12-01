package ar.edu.utn.frc.tup.p4.security;

import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/**
 * Unit tests for {@link IdentityHeaderAuthenticationFilter}: verifies the
 * {@code Authentication} it builds from each identity header combination
 * (issue #108), without booting a Spring context.
 */
class IdentityHeaderAuthenticationFilterTest {

    private final IdentityHeaderAuthenticationFilter filter = new IdentityHeaderAuthenticationFilter();

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void authenticatesAUserPrincipalWithRolePrefixedAuthorities() throws Exception {
        final MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/sandbox/executions/1");
        request.addHeader("X-Principal-Type", "user");
        request.addHeader("X-User-Id", "user-42");
        request.addHeader("X-User-Roles", "STUDENT,ADMIN");

        filter.doFilter(request, new MockHttpServletResponse(), mock(FilterChain.class));

        final Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        assertThat(authentication).isNotNull();
        assertThat(authentication.getName()).isEqualTo("user-42");
        assertThat(authentication.getAuthorities())
                .extracting(Object::toString)
                .containsExactlyInAnyOrder("ROLE_STUDENT", "ROLE_ADMIN", "IDENTITY_USER");
    }

    @Test
    void authenticatesAServicePrincipalMappingMsScopeToRoleMs() throws Exception {
        final MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/sandbox/executions");
        request.addHeader("X-Principal-Type", "service");
        request.addHeader("X-Service-Id", "gateway-service");
        request.addHeader("X-Service-Scopes", "MS,sandbox.executions.use");

        filter.doFilter(request, new MockHttpServletResponse(), mock(FilterChain.class));

        final Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        assertThat(authentication).isNotNull();
        assertThat(authentication.getName()).isEqualTo("gateway-service");
        assertThat(authentication.getAuthorities())
                .extracting(Object::toString)
                .containsExactlyInAnyOrder("ROLE_MS", "sandbox.executions.use");
    }

    @Test
    void leavesTheRequestAnonymousWhenNoIdentityHeadersArePresent() throws Exception {
        final MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/sandbox/executions/1");

        filter.doFilter(request, new MockHttpServletResponse(), mock(FilterChain.class));

        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
    }

    @Test
    void discardsServiceScopesStartingWithRolePrefix() throws Exception {
        final MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/sandbox/executions/1");
        request.addHeader("X-Principal-Type", "service");
        request.addHeader("X-Service-Id", "rogue-service");
        request.addHeader("X-Service-Scopes", "ROLE_PROFESSOR,ROLE_ADMIN");

        filter.doFilter(request, new MockHttpServletResponse(), mock(FilterChain.class));

        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
    }

    @Test
    void filtersOutRolePrefixedScopesFromMixedListWhilePreservingValidScopes() throws Exception {
        final MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/sandbox/executions");
        request.addHeader("X-Principal-Type", "service");
        request.addHeader("X-Service-Id", "gateway-service");
        request.addHeader("X-Service-Scopes", "MS,ROLE_PROFESSOR,sandbox.executions.use,ROLE_ADMIN");

        filter.doFilter(request, new MockHttpServletResponse(), mock(FilterChain.class));

        final Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        assertThat(authentication).isNotNull();
        assertThat(authentication.getName()).isEqualTo("gateway-service");
        assertThat(authentication.getAuthorities())
                .extracting(Object::toString)
                .containsExactlyInAnyOrder("ROLE_MS", "sandbox.executions.use");
    }

    @Test
    void discardsRoleMsScopeAndOnlyAcceptsCanonicalMs() throws Exception {
        final MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/sandbox/executions");
        request.addHeader("X-Principal-Type", "service");
        request.addHeader("X-Service-Id", "misconfigured-service");
        request.addHeader("X-Service-Scopes", "ROLE_MS");

        filter.doFilter(request, new MockHttpServletResponse(), mock(FilterChain.class));

        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
    }

    @Test
    void plainScopeWithoutRolePrefixRemainsPlainAuthority() throws Exception {
        final MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/sandbox/executions/1");
        request.addHeader("X-Principal-Type", "service");
        request.addHeader("X-Service-Id", "custom-service");
        request.addHeader("X-Service-Scopes", "PROFESSOR,sandbox.executions.read");

        filter.doFilter(request, new MockHttpServletResponse(), mock(FilterChain.class));

        final Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        assertThat(authentication).isNotNull();
        assertThat(authentication.getName()).isEqualTo("custom-service");
        assertThat(authentication.getAuthorities())
                .extracting(Object::toString)
                .containsExactlyInAnyOrder("PROFESSOR", "sandbox.executions.read");
    }

    @Test
    void handlesWhitespaceAroundRolePrefixedScopesAndDiscardsThem() throws Exception {
        final MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/sandbox/executions");
        request.addHeader("X-Principal-Type", "service");
        request.addHeader("X-Service-Id", "spacey-service");
        request.addHeader("X-Service-Scopes", "  ROLE_PROFESSOR  ,  ROLE_ADMIN  , MS ");

        filter.doFilter(request, new MockHttpServletResponse(), mock(FilterChain.class));

        final Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        assertThat(authentication).isNotNull();
        assertThat(authentication.getName()).isEqualTo("spacey-service");
        assertThat(authentication.getAuthorities())
                .extracting(Object::toString)
                .containsExactly("ROLE_MS");
    }

    @Test
    void handlesWhitespaceOnlyServiceScopesLeavingRequestAnonymous() throws Exception {
        final MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/sandbox/executions/1");
        request.addHeader("X-Principal-Type", "service");
        request.addHeader("X-Service-Id", "blank-service");
        request.addHeader("X-Service-Scopes", "   ,  , ");

        filter.doFilter(request, new MockHttpServletResponse(), mock(FilterChain.class));

        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
    }
}
