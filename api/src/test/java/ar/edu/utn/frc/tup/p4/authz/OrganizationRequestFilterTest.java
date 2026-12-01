package ar.edu.utn.frc.tup.p4.authz;

import ar.edu.utn.frc.tup.p4.TestOrganizationIds;
import ar.edu.utn.frc.tup.p4.shared.errors.ProblemResponseWriter;
import ar.edu.utn.frc.tup.p4.shared.errors.TestProblems;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Locale;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.assertj.core.api.Assertions.assertThat;

class OrganizationRequestFilterTest {

    private static final String PRIVATE_PATH = "/api/sandbox";
    private static final String PUBLIC_PATH = "/api/sandbox/public";
    private static final String EXECUTIONS_PATH = PRIVATE_PATH + "/executions";
    private static final String ORG = TestOrganizationIds.ORGANIZATION_ID.toString();
    private static final String ORG_REQUIRED = "https://tpi.utn.frc/errors/organization-required";
    private static final String ORG_MISMATCH = "https://tpi.utn.frc/errors/organization-mismatch";

    private final ObjectMapper mapper = new ObjectMapper();
    private final OrganizationRequestFilter filter = new OrganizationRequestFilter(
            new AuthzProperties(),
            new ProblemResponseWriter(mapper, TestProblems.factory()),
            TestProblems.factory(),
            PRIVATE_PATH,
            PUBLIC_PATH);

    @Test
    void letsTenantRequestThroughWhenHeaderAndOptionalQueryAgree() throws Exception {
        final MockHttpServletRequest request = request(EXECUTIONS_PATH, "service", ORG);
        request.setParameter("organization_id", ORG.toUpperCase(Locale.ROOT));

        final Outcome outcome = run(request);

        assertThat(outcome.chainCalled()).isTrue();
        assertThat(outcome.response().getStatus()).isEqualTo(200);
    }

    @Test
    void requiresOrganizationHeaderForServiceTenantRequests() throws Exception {
        assertProblem(run(request(EXECUTIONS_PATH, "service", null)), 403, ORG_REQUIRED);
    }

    @Test
    void requiresOrganizationHeaderForPersonTenantRequests() throws Exception {
        assertProblem(run(request(EXECUTIONS_PATH, "user", null)), 403, ORG_REQUIRED);
    }

    @Test
    void rejectsMalformedOrRepeatedOrganizationQueryWithBadRequest() throws Exception {
        final MockHttpServletRequest malformed = request(EXECUTIONS_PATH, "user", ORG);
        malformed.setParameter("organization_id", "not-a-uuid");
        assertProblem(run(malformed), 400, "https://tpi.utn.frc/errors/validation-error");

        final MockHttpServletRequest repeated = request(EXECUTIONS_PATH, "service", ORG);
        repeated.setParameter("organization_id", ORG, ORG);
        assertProblem(run(repeated), 400, "https://tpi.utn.frc/errors/validation-error");
    }

    @Test
    void rejectsQueryThatDoesNotMatchGatewayOrganization() throws Exception {
        final MockHttpServletRequest request = request(EXECUTIONS_PATH, "service", ORG);
        request.setParameter("organization_id", "33333333-3333-4333-8333-333333333333");

        assertProblem(run(request), 403, ORG_MISMATCH);
    }

    @Test
    void leavesPublicAndNonApiPathsOutsideTenantEnforcement() throws Exception {
        assertThat(run(request(PUBLIC_PATH + "/grading-jobs/1/manifest", "service", null)).chainCalled()).isTrue();
        assertThat(run(request("/actuator/health", "service", null)).chainCalled()).isTrue();
    }

    @Test
    void leavesPlatformConfigurationAndDiagnosticRoutesOutsideTenantEnforcement() throws Exception {
        assertThat(run(request(PRIVATE_PATH + "/admin/pipeline-targets", "user", null)).chainCalled()).isTrue();
        assertThat(run(request(PRIVATE_PATH + "/admin/grading/profiles/1", "user", null)).chainCalled()).isTrue();
        assertThat(run(request(PRIVATE_PATH + "/whoami", "service", null)).chainCalled()).isTrue();
        assertThat(run(request(PRIVATE_PATH + "/internal", "service", null)).chainCalled()).isTrue();
    }

    @Test
    void exemptsOnlyTheExactSqlCapabilityPathFromTheOrganizationRequirement() throws Exception {
        final String sql = PRIVATE_PATH + "/sql/operations";
        assertThat(run(request(sql + "/capability", "service", null)).chainCalled()).isTrue();
        assertProblem(run(request(sql, "service", null)), 403, ORG_REQUIRED);
        assertProblem(run(request(sql + "/11111111-1111-1111-1111-111111111111", "service", null)), 403, ORG_REQUIRED);
        assertProblem(run(request(sql + "/capability/x", "service", null)), 403, ORG_REQUIRED);
    }

    @Test
    void doesNotTreatAPathThatOnlySharesThePrefixAsPrivate() throws Exception {
        assertThat(run(request(PRIVATE_PATH + "-docs/index", "user", null)).chainCalled()).isTrue();
    }

    private void assertProblem(final Outcome outcome, final int status, final String type) throws Exception {
        assertThat(outcome.chainCalled()).isFalse();
        assertThat(outcome.response().getStatus()).isEqualTo(status);
        assertThat(outcome.response().getContentType()).isEqualTo("application/problem+json");
        final JsonNode body = mapper.readTree(outcome.response().getContentAsByteArray());
        assertThat(body.path("type").asText()).isEqualTo(type);
    }

    private Outcome run(final MockHttpServletRequest request) throws Exception {
        final MockHttpServletResponse response = new MockHttpServletResponse();
        final MockFilterChain chain = new MockFilterChain();
        filter.doFilter(request, response, chain);
        return new Outcome(response, chain.getRequest() != null);
    }

    private static MockHttpServletRequest request(final String uri, final String principalType,
                                                  final String organizationId) {
        final MockHttpServletRequest request = new MockHttpServletRequest("GET", uri);
        request.addHeader("X-Principal-Type", principalType);
        if (organizationId != null) {
            request.addHeader("X-Organization-Id", organizationId);
        }
        return request;
    }

    private record Outcome(MockHttpServletResponse response, boolean chainCalled) {
    }
}
