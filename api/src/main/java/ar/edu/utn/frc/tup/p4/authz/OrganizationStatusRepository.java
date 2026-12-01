package ar.edu.utn.frc.tup.p4.authz;

import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Durable local projection of organization lifecycle events. */
@Repository
public class OrganizationStatusRepository {
    /** JDBC access to the durable organization projection. */
    private final JdbcTemplate jdbcTemplate;

    /** Creates the repository with its JDBC adapter.
     * @param template JDBC access to the application database
     */
    public OrganizationStatusRepository(final JdbcTemplate template) {
        jdbcTemplate = template;
    }

    /** Returns whether the organization is known and active.
     * @param organizationId organization to inspect
     * @return whether its projected state is active
     */
    public boolean isActive(final UUID organizationId) {
        Integer count = jdbcTemplate.queryForObject("SELECT count(*) FROM organization_status "
                + "WHERE organization_id = ? AND status = 'ACTIVE'", Integer.class, organizationId);
        return count != null && count == 1;
    }

    /** Applies an authenticated Users lifecycle event idempotently.
     * @param organizationId organization whose status changed
     * @param status new lifecycle status
     */
    public void upsert(final UUID organizationId, final String status) {
        jdbcTemplate.update("INSERT INTO organization_status (organization_id, status, updated_at) "
                        + "VALUES (?, ?, CURRENT_TIMESTAMP) ON CONFLICT (organization_id) DO UPDATE "
                        + "SET status = EXCLUDED.status, updated_at = EXCLUDED.updated_at",
                organizationId, status);
    }
}
