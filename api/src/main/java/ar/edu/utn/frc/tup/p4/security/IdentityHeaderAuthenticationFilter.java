package ar.edu.utn.frc.tup.p4.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.Arrays;
import java.util.List;
import java.util.ArrayList;

// The gateway strips and re-injects these headers itself, so their presence
// here is trusted; this filter never reads a JWT on its own.
/**
 * Builds the request {@code Authentication} from the identity headers the
 * gateway injects after validating the caller's JWT (issue #108):
 * {@code X-Principal-Type} selects a user or a service principal, and its
 * roles/scopes become granted authorities.
 */
@Component
public final class IdentityHeaderAuthenticationFilter extends OncePerRequestFilter {

    /** Selects a user or a service principal. */
    static final String PRINCIPAL_TYPE_HEADER = "X-Principal-Type";
    /** Carries the user id for a user principal. */
    static final String USER_ID_HEADER = "X-User-Id";
    /** Comma-separated roles for a user principal. */
    static final String USER_ROLES_HEADER = "X-User-Roles";
    /** Carries the service id for a service principal. */
    static final String SERVICE_ID_HEADER = "X-Service-Id";
    /** Comma-separated scopes for a service principal. */
    static final String SERVICE_SCOPES_HEADER = "X-Service-Scopes";

    /** Value of {@link #PRINCIPAL_TYPE_HEADER} for a user principal. */
    private static final String USER_PRINCIPAL_TYPE = "user";
    /** Value of {@link #PRINCIPAL_TYPE_HEADER} for a service principal. */
    private static final String SERVICE_PRINCIPAL_TYPE = "service";
    /** The scope that maps to the {@code MS} role instead of a plain authority. */
    static final String SERVICE_ROLE_SCOPE = "MS";
    /** Prefix Spring Security expects on role-based authorities. */
    private static final String ROLE_PREFIX = "ROLE_";
    /** Authentication marker for valid users whose identity carries no roles. */
    private static final String IDENTITY_AUTHORITY = "IDENTITY_USER";

    @Override
    protected void doFilterInternal(final HttpServletRequest request, final HttpServletResponse response,
            final FilterChain filterChain) throws ServletException, IOException {
        final String principalType = request.getHeader(PRINCIPAL_TYPE_HEADER);
        if (USER_PRINCIPAL_TYPE.equalsIgnoreCase(principalType)) {
            final List<GrantedAuthority> authorities = new ArrayList<>(
                    rolesToAuthorities(request.getHeader(USER_ROLES_HEADER)));
            authorities.add(new SimpleGrantedAuthority(IDENTITY_AUTHORITY));
            authenticate(request.getHeader(USER_ID_HEADER), authorities);
        } else if (SERVICE_PRINCIPAL_TYPE.equalsIgnoreCase(principalType)) {
            authenticate(request.getHeader(SERVICE_ID_HEADER), scopesToAuthorities(request.getHeader(SERVICE_SCOPES_HEADER)));
        }
        filterChain.doFilter(request, response);
    }

    private void authenticate(final String principal, final List<GrantedAuthority> authorities) {
        if (principal == null || principal.isBlank() || authorities.isEmpty()) {
            return;
        }
        final UsernamePasswordAuthenticationToken authentication =
                UsernamePasswordAuthenticationToken.authenticated(principal, null, authorities);
        SecurityContextHolder.getContext().setAuthentication(authentication);
    }

    private List<GrantedAuthority> rolesToAuthorities(final String rolesHeader) {
        return splitCsv(rolesHeader).stream()
                .<GrantedAuthority>map(role -> new SimpleGrantedAuthority(ROLE_PREFIX + role))
                .toList();
    }

    private List<GrantedAuthority> scopesToAuthorities(final String scopesHeader) {
        // Role authorities (ROLE_*) must only originate from user roles (X-User-Roles).
        // Any service scope prefixed with ROLE_ is discarded to prevent role confusion
        // or privilege escalation (issue #299). The canonical microservice role authority
        // ROLE_MS is only produced from the literal scope MS.
        return splitCsv(scopesHeader).stream()
                .filter(scope -> !scope.startsWith(ROLE_PREFIX))
                .<GrantedAuthority>map(scope -> SERVICE_ROLE_SCOPE.equals(scope)
                        ? new SimpleGrantedAuthority(ROLE_PREFIX + SERVICE_ROLE_SCOPE)
                        : new SimpleGrantedAuthority(scope))
                .toList();
    }

    private List<String> splitCsv(final String value) {
        if (value == null || value.isBlank()) {
            return List.of();
        }
        return Arrays.stream(value.split(","))
                .map(String::trim)
                .filter(part -> !part.isEmpty())
                .toList();
    }
}
