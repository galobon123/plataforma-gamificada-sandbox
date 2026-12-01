package ar.edu.utn.frc.tup.p4;

import java.sql.SQLException;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;

/**
 * {@link AbstractPostgresTest} plus the production Flyway migration: the fresh
 * database of each subclass is migrated to the latest version before its first
 * test, so no state is shared between classes.
 *
 * <p>Subclasses that need extra setup (a {@code JdbcTemplate}, a store) do it
 * in their own {@code @BeforeAll}, which runs after {@link #migrate()}.</p>
 */
public abstract class AbstractPostgresMigrationTest extends AbstractPostgresTest {

    @BeforeAll
    static void migrate() throws SQLException {
        Flyway.configure()
                .dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
                .load()
                .migrate();
    }
}
