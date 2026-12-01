package ar.edu.utn.frc.tup.p4;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Pins the sharing contract of {@link AbstractPostgresMigrationTest}: one
 * container per JVM, one fresh and fully migrated database per test class.
 * A second class lifecycle is simulated by invoking the base {@code @BeforeAll}
 * methods again, which is what JUnit does before the next subclass.
 */
class SharedPostgresContainerTest extends AbstractPostgresMigrationTest {

    @Test
    void nextClassLifecycleKeepsTheContainerButGetsAnEmptyMigratedDatabase() throws Exception {
        final String containerId = postgres.getContainerId();
        final int port = postgres.getFirstMappedPort();
        final String firstDatabase = postgres.getDatabaseName();
        execute("CREATE TABLE leaked_from_previous_class (id int)");

        createFreshDatabase();
        migrate();

        assertThat(postgres.getContainerId()).isEqualTo(containerId);
        assertThat(postgres.getFirstMappedPort()).isEqualTo(port);
        assertThat(postgres.getDatabaseName()).isNotEqualTo(firstDatabase);
        assertThat(count("SELECT count(*) FROM information_schema.tables "
                + "WHERE table_name = 'leaked_from_previous_class'")).isZero();
        assertThat(count("SELECT count(*) FROM flyway_schema_history WHERE success")).isPositive();
    }

    private static void execute(final String sql) throws Exception {
        try (Connection conn = connect(); Statement st = conn.createStatement()) {
            st.execute(sql);
        }
    }

    private static int count(final String sql) throws Exception {
        try (Connection conn = connect(); Statement st = conn.createStatement();
                ResultSet rs = st.executeQuery(sql)) {
            rs.next();
            return rs.getInt(1);
        }
    }

    private static Connection connect() throws Exception {
        return DriverManager.getConnection(
                postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
    }
}
