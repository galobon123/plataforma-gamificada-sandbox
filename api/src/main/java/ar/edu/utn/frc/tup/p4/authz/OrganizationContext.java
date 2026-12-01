package ar.edu.utn.frc.tup.p4.authz;

import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/** Resolves the tenant only from the organization header installed by the Gateway. */
@Component
public final class OrganizationContext {

    /** Header names from the authz starter. */
    private final AuthzProperties authzProperties;

    /** Creates the context.
     * @param properties authz header configuration
     */
    public OrganizationContext(final AuthzProperties properties) {
        authzProperties = properties;
    }

    /** Returns the organization supplied by the Gateway.
     * @return owning organization
     * @throws ResourceNotFoundException if called without a valid HTTP organization context
     */
    public UUID currentOrganizationId() {
        var attributes = RequestContextHolder.getRequestAttributes();
        if (!(attributes instanceof ServletRequestAttributes servlet)) {
            throw new ResourceNotFoundException();
        }
        final String header = servlet.getRequest().getHeader(authzProperties.getHeaders().getOrganizationId());
        return OrganizationIds.parse(header).orElseThrow(ResourceNotFoundException::new);
    }

    /** Returns validated request correlation fields from the starter identity parser.
     * @return identity and correlation fields for the current request
     */
    public AuthzIdentity currentIdentity() {
        return AuthzIdentity.current(authzProperties.getHeaders());
    }
}
