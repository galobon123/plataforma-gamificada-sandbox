package ar.edu.utn.frc.tup.p4.authz;

import ar.edu.utn.frc.tup.p4.shared.errors.ErrorCode;
import ar.edu.utn.frc.tup.p4.shared.errors.ProblemFactory;
import ar.edu.utn.frc.tup.p4.shared.errors.ProblemResponseWriter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.net.URI;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/** Enforces tenant-route organization headers and compares the optional organization query value. */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 1)
public final class OrganizationRequestFilter extends OncePerRequestFilter {

    /** Principal type assigned to a human gateway identity. */
    private static final String PERSON_PRINCIPAL_TYPE = "user";
    /** Principal type assigned to a validated service gateway identity. */
    private static final String SERVICE_PRINCIPAL_TYPE = "service";
    /** Query value is comparison-only; it never supplies tenant context. */
    private static final String ORGANIZATION_QUERY_PARAM = "organization_id";
    /** Organization id required by tenant-scoped API operations. */
    private static final String ORGANIZATION_REQUIRED_TYPE =
            "https://tpi.utn.frc/errors/organization-required";
    /** Query/header mismatch contract. */
    private static final String ORGANIZATION_MISMATCH_TYPE =
            "https://tpi.utn.frc/errors/organization-mismatch";

    /** Header names configured for the Gateway identity contract. */
    private final AuthzProperties authzProperties;
    /** Writes the shared RFC 9457 problem body. */
    private final ProblemResponseWriter problemResponseWriter;
    /** Builds the shared RFC 9457 problem shape. */
    private final ProblemFactory problemFactory;
    /** Private tenant API prefix. */
    private final String privateApiPath;
    /** Explicit public path prefix, outside tenant enforcement. */
    private final String publicApiPath;
    /** Private routes that operate on platform state or provide diagnostics, not tenant resources. */
    private static final String[] ORGANIZATION_EXEMPT_SUFFIXES = {
            "/admin/pipeline-targets", "/admin/grading/profiles", "/whoami", "/internal"
    };
    /** Global answers that are not tenant data. Matched exactly: the routes next to them stay tenant-scoped. */
    private static final String[] ORGANIZATION_EXEMPT_EXACT = {"/sql/operations/capability"};

    /** Creates the request filter.
     * @param authz identity header configuration
     * @param responseWriter shared problem response writer
     * @param problems shared problem shape factory
     * @param privatePath private API path prefix
     * @param publicPath public API path prefix
     */
    public OrganizationRequestFilter(final AuthzProperties authz,
            final ProblemResponseWriter responseWriter,
            final ProblemFactory problems,
            @Value("${app.api.private-path}") final String privatePath,
            @Value("${app.api.public-path}") final String publicPath) {
        authzProperties = authz;
        problemResponseWriter = responseWriter;
        problemFactory = problems;
        privateApiPath = privatePath;
        publicApiPath = publicPath;
    }

    @Override
    protected void doFilterInternal(final HttpServletRequest request, final HttpServletResponse response,
            final FilterChain filterChain) throws ServletException, IOException {
        if (!isTenantApiRequest(request) || !isGatewayIdentity(request)) {
            filterChain.doFilter(request, response);
            return;
        }

        final String organizationHeader = request.getHeader(authzProperties.getHeaders().getOrganizationId());
        final var headerOrganization = OrganizationIds.parse(organizationHeader);
        if (headerOrganization.isEmpty()) {
            writeProblem(request, response, HttpStatus.FORBIDDEN, ErrorCode.FORBIDDEN,
                    "An organization context is required for this request.", ORGANIZATION_REQUIRED_TYPE);
            return;
        }

        final String[] queryValues = request.getParameterValues(ORGANIZATION_QUERY_PARAM);
        if (queryValues != null) {
            if (queryValues.length != 1 || OrganizationIds.parse(queryValues[0]).isEmpty()) {
                writeProblem(request, response, HttpStatus.BAD_REQUEST, ErrorCode.VALIDATION_ERROR,
                        "organization_id must be a single UUID.", null);
                return;
            }
            if (!headerOrganization.get().equals(OrganizationIds.parse(queryValues[0]).orElseThrow())) {
                writeProblem(request, response, HttpStatus.FORBIDDEN, ErrorCode.FORBIDDEN,
                        "The organization_id query value does not match the Gateway organization context.",
                        ORGANIZATION_MISMATCH_TYPE);
                return;
            }
        }
        filterChain.doFilter(request, response);
    }

    private boolean isTenantApiRequest(final HttpServletRequest request) {
        final String path = request.getRequestURI();
        final boolean privateApi = path.equals(privateApiPath) || path.startsWith(privateApiPath + "/");
        final boolean publicApi = path.equals(publicApiPath) || path.startsWith(publicApiPath + "/");
        return privateApi && !publicApi && !isOrganizationExemptPath(path);
    }

    private boolean isOrganizationExemptPath(final String path) {
        for (final String suffix : ORGANIZATION_EXEMPT_SUFFIXES) {
            final String exemptPath = privateApiPath + suffix;
            if (path.equals(exemptPath) || path.startsWith(exemptPath + "/")) {
                return true;
            }
        }
        for (final String exact : ORGANIZATION_EXEMPT_EXACT) {
            if (path.equals(privateApiPath + exact)) {
                return true;
            }
        }
        return false;
    }

    private boolean isGatewayIdentity(final HttpServletRequest request) {
        final String principalType = request.getHeader(authzProperties.getHeaders().getPrincipalType());
        return PERSON_PRINCIPAL_TYPE.equalsIgnoreCase(principalType)
                || SERVICE_PRINCIPAL_TYPE.equalsIgnoreCase(principalType);
    }

    private void writeProblem(final HttpServletRequest request, final HttpServletResponse response,
            final HttpStatus status, final ErrorCode code, final String detail, final String type) throws IOException {
        var problem = problemFactory.of(status, code, detail, request);
        if (type != null) {
            problem.type(URI.create(type));
        }
        problemResponseWriter.write(response, problem);
    }
}
