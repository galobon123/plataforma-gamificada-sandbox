package ar.edu.utn.frc.tup.p4.security;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Diagnostic endpoints for the gateway integration round trip (skill
 * {@code integrate-micro-gateway}, script {@code test-round-trip.sh}): an
 * anonymous ping and an authenticated whoami. The legacy internal endpoint is
 * also declared here but is {@code denyAll()} for every caller, so a round trip
 * must expect 403 from it; it stays closed until it has an approved permission
 * and service scope.
 */
@RestController
public class GatewayDiagnosticsController {

    /** Reports what is actually registered in Eureka, not a hardcoded name. */
    @Value("${spring.application.name}")
    private String serviceName;

    /**
     * Anonymous check: proves the gateway allowlists this path and does not
     * propagate a client-spoofed identity header to it.
     *
     * @param request the incoming request
     * @return the received headers and (empty) authorities
     */
    @GetMapping("${app.api.public-path}/ping")
    public Map<String, Object> ping(final HttpServletRequest request) {
        return respond(request, null);
    }

    /**
     * Any authenticated caller: echoes back the identity the gateway built.
     *
     * @param request the incoming request
     * @param auth the authentication built from the gateway's identity headers
     * @return the received headers, principal name and authorities
     */
    @GetMapping("${app.api.private-path}/whoami")
    public Map<String, Object> whoami(final HttpServletRequest request, final Authentication auth) {
        return respond(request, auth);
    }

    /**
     * Legacy diagnostic endpoint. It remains closed because it has no declared
     * permission and service scope.
     *
     * @param request the incoming request
     * @param auth the authentication built from the gateway's identity headers
     * @return the received headers, principal name and authorities
     */
    @GetMapping("${app.api.private-path}/internal")
    @PreAuthorize("denyAll()")
    public Map<String, Object> internal(final HttpServletRequest request, final Authentication auth) {
        return respond(request, auth);
    }

    private Map<String, Object> respond(final HttpServletRequest request, final Authentication auth) {
        final Map<String, String> headers = new LinkedHashMap<>();
        List.of("X-Principal-Type", "X-User-Id", "X-User-Roles",
                "X-Service-Id", "X-Service-Scopes", "X-Request-Id")
                .forEach(header -> headers.put(header, request.getHeader(header)));

        final Map<String, Object> body = new LinkedHashMap<>();
        body.put("service", serviceName);
        body.put("path", request.getRequestURI());
        body.put("received_headers", headers);
        body.put("principal", auth == null ? null : auth.getName());
        body.put("authorities", auth == null ? List.of()
                : auth.getAuthorities().stream().map(GrantedAuthority::getAuthority).sorted().toList());
        return body;
    }
}
