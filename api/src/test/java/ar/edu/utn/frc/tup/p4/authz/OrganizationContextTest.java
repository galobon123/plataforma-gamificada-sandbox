package ar.edu.utn.frc.tup.p4.authz;

import ar.edu.utn.frc.tup.p4.TestOrganizationIds;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class OrganizationContextTest {

    private final AuthzProperties authz = new AuthzProperties();

    @AfterEach
    void clearRequestContext() {
        RequestContextHolder.resetRequestAttributes();
    }

    @Test
    void resolvesTenantFromTheGatewayOrganizationHeader() {
        bind(request(TestOrganizationIds.ORGANIZATION_ID.toString()));

        assertThat(new OrganizationContext(authz).currentOrganizationId())
                .isEqualTo(TestOrganizationIds.ORGANIZATION_ID);
    }

    @Test
    void neverUsesOrganizationQueryAsTenantContext() {
        final MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/sandbox/executions");
        request.setParameter("organization_id", TestOrganizationIds.ORGANIZATION_ID.toString());
        bind(request);

        assertThatThrownBy(() -> new OrganizationContext(authz).currentOrganizationId())
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void rejectsMissingOrMalformedOrganizationHeader() {
        for (String value : new String[] {null, "not-a-uuid", " "}) {
            bind(request(value));
            assertThatThrownBy(() -> new OrganizationContext(authz).currentOrganizationId())
                    .isInstanceOf(ResourceNotFoundException.class);
        }
    }

    @Test
    void rejectsAccessWithoutARequestContext() {
        assertThatThrownBy(() -> new OrganizationContext(authz).currentOrganizationId())
                .isInstanceOf(ResourceNotFoundException.class);
    }

    private static MockHttpServletRequest request(final String organizationId) {
        final MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/sandbox/executions");
        if (organizationId != null) {
            request.addHeader("X-Organization-Id", organizationId);
        }
        return request;
    }

    private static void bind(final MockHttpServletRequest request) {
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
    }
}
