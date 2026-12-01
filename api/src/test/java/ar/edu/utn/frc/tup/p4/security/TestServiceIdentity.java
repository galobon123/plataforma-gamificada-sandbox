package ar.edu.utn.frc.tup.p4.security;

import ar.edu.utn.frc.tup.p4.TestOrganizationIds;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * Default identity headers for tests that exercise a protected endpoint
 * (issue #108) without asserting on authorization itself: a service
 * principal with the {@code MS} role and the sandbox executions scope,
 * applied via {@code MockMvc}'s {@code defaultRequest} so every request
 * built with the resulting {@code MockMvc} instance carries it.
 */
public final class TestServiceIdentity {

    private TestServiceIdentity() {
    }

    public static MockHttpServletRequestBuilder withServiceIdentity(final MockHttpServletRequestBuilder builder) {
        return builder
                .header("X-Principal-Type", "service")
                .header("X-Service-Id", "test-service")
                .header("X-Service-Scopes", "MS,sandbox.executions.use")
                .header("X-Organization-Id", TestOrganizationIds.ORGANIZATION_ID.toString());
    }
}
