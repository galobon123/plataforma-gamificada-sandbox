package ar.edu.utn.frc.tup.p4.authz;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.p4.security.RoleProperties;
import ar.edu.utn.frc.tup.p4.shared.errors.ProblemFactory;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.ProblemDetail;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

class SandboxAuthzConfigurationTest {
    @AfterEach
    void clearRequestContext() {
        RequestContextHolder.resetRequestAttributes();
    }

    @Test
    void legacyAuthorizationUsesConfiguredRoleNames() {
        RoleProperties properties = new RoleProperties(List.of("INSTRUCTOR"), List.of("PLATFORM_ADMIN"));
        AuthzIdentity identity = new AuthzIdentity(UUID.randomUUID(), UUID.randomUUID(),
                Set.of("INSTRUCTOR"), false, true, null, null, null);

        LegacyAuthorization legacy = new SandboxAuthzConfiguration().sandboxLegacyAuthorization(properties);

        assertThat(legacy.allowed(identity, new String[] {"teacher"})).isTrue();
        assertThat(legacy.allowed(identity, new String[] {"admin"})).isFalse();

        AuthzIdentity legacyStringId = new AuthzIdentity(null, null, Set.of("INSTRUCTOR"), false,
                false, null, null, null);
        assertThat(legacy.allowed(legacyStringId, new String[] {"teacher"})).isTrue();
    }

    @Test
    void authorizationErrorsUseSharedProblemShapeAndStarterTypeUris() {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/sandbox/admin");
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
        ProblemFactory problems = new ProblemFactory(Clock.fixed(Instant.parse("2026-10-21T00:00:00Z"), ZoneOffset.UTC));
        AuthzErrorResponder responder = new SandboxAuthzConfiguration().sandboxAuthzErrorResponder(problems);

        ProblemDetail denied = (ProblemDetail) responder.denied().getBody();
        ProblemDetail missing = (ProblemDetail) responder.notFound().getBody();

        assertThat(denied.getType()).hasToString("https://tpi.utn.frc/errors/access-denied");
        assertThat(denied.getProperties()).containsKeys("code", "params", "errors", "timestamp");
        assertThat(missing.getType()).hasToString("https://tpi.utn.frc/errors/not-found");
        assertThat(missing.getProperties()).containsKeys("code", "params", "errors", "timestamp");
    }
}
