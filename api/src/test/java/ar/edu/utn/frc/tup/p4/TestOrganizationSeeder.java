package ar.edu.utn.frc.tup.p4;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Registers {@link TestOrganizationIds#ORGANIZATION_ID} as an ACTIVE organization in every Spring test context
 * that has a database, so fixtures scoped to it are visible to the queries that require an active organization.
 * Contexts without the {@code organization_status} table are left untouched.
 */
@Component
class TestOrganizationSeeder implements ApplicationRunner {

    /** Idempotent insert: the status row survives between tests that share a container. */
    private static final String SEED_SQL = "INSERT INTO organization_status (organization_id, status) "
            + "VALUES (?, 'ACTIVE') ON CONFLICT (organization_id) DO UPDATE SET status = 'ACTIVE'";

    /** Absent in contexts without persistence. */
    private final ObjectProvider<JdbcTemplate> jdbcTemplate;

    TestOrganizationSeeder(final ObjectProvider<JdbcTemplate> jdbc) {
        jdbcTemplate = jdbc;
    }

    @Override
    public void run(final ApplicationArguments args) {
        final JdbcTemplate jdbc = jdbcTemplate.getIfAvailable();
        if (jdbc == null) {
            return;
        }
        try {
            jdbc.update(SEED_SQL, TestOrganizationIds.ORGANIZATION_ID);
        } catch (DataAccessException ignored) {
            // Context without the organization scope schema: nothing to seed.
        }
    }
}
