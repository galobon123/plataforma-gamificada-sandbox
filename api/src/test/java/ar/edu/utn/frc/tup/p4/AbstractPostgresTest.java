package ar.edu.utn.frc.tup.p4;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeAll;
import org.testcontainers.containers.PostgreSQLContainer;

/**
 * Single place that fixes the PostgreSQL version and owns the Testcontainers
 * PostgreSQL container of the integration tests. One container is started per
 * test JVM (Testcontainers' Ryuk removes it at exit) and every subclass gets
 * its own fresh, EMPTY database inside it before its first test, so no state
 * is shared between classes. No migration is applied here: classes that need
 * the production schema extend {@link AbstractPostgresMigrationTest}; classes
 * that stage Flyway themselves or rely on Spring's Flyway autoconfiguration
 * extend this class directly.
 *
 * <p>Only two classes keep an independent container, each with its reason:
 * {@code ReadinessBehaviorIntegrationTest} stops its container, and
 * {@code DryRunChallengeLimitIntegrationTest} needs its own database and
 * credentials. Test classes run sequentially in one JVM, so the database name
 * switched here is the one {@code postgres.getJdbcUrl()} reports while a class
 * runs, and it is set before any Spring context of the class is created.</p>
 */
public abstract class AbstractPostgresTest {

    /** The only PostgreSQL image used by tests; matches the production version. */
    public static final String IMAGE = "postgres:16-alpine";

    protected static final PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>(IMAGE)
            // Cached Spring contexts keep their Hikari pools open while later classes run.
            .withCommand("postgres", "-c", "max_connections=500");

    private static final String ADMIN_DATABASE = postgres.getDatabaseName();

    private static final AtomicInteger DATABASES = new AtomicInteger();

    static {
        postgres.start();
    }

    @BeforeAll
    static void createFreshDatabase() throws SQLException {
        final String database = "test_" + DATABASES.incrementAndGet();
        try (Connection conn = DriverManager.getConnection(
                postgres.withDatabaseName(ADMIN_DATABASE).getJdbcUrl(),
                postgres.getUsername(), postgres.getPassword());
                Statement st = conn.createStatement()) {
            st.execute("CREATE DATABASE " + database);
        }
        postgres.withDatabaseName(database);
    }
}
