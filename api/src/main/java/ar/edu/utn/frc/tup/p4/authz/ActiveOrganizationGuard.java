package ar.edu.utn.frc.tup.p4.authz;

import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Refuses new work for an organization that is not ACTIVE in {@code organization_status}. A grading job is only
 * claimed for an ACTIVE organization, so accepting one for any other would leave it PENDING forever.
 */
@Component
public class ActiveOrganizationGuard {

    /** Logger. */
    private static final Logger LOGGER = LoggerFactory.getLogger(ActiveOrganizationGuard.class);

    /** Durable projection of organization lifecycle state. */
    private final OrganizationStatusRepository statusRepository;

    /** Creates the guard.
     * @param repository projection of organization lifecycle state
     */
    public ActiveOrganizationGuard(final OrganizationStatusRepository repository) {
        statusRepository = repository;
    }

    /** Fails unless the organization is ACTIVE.
     * @param organizationId organization the work would belong to
     * @throws ResourceNotFoundException if the organization is suspended or has no status row
     */
    public void requireActive(final UUID organizationId) {
        // A missing row is treated like an unknown organization: 404, as the former ON mode answered.
        if (!statusRepository.isActive(organizationId)) {
            LOGGER.warn("Work refused: organization {} is not ACTIVE in organization_status. It needs a row there "
                    + "(events listener with MULTI_ORG_EVENTS_ENABLED, or a seed).", organizationId);
            throw new ResourceNotFoundException();
        }
    }
}
