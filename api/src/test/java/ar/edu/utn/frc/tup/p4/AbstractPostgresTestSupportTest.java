package ar.edu.utn.frc.tup.p4;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Pins the contract of {@link AbstractPostgresTest}: the shared container with
 * a fresh, empty database per test class and no Flyway history. A second class
 * lifecycle is simulated by invoking the base {@code @BeforeAll} again, which
 * is what JUnit does before the next subclass.
 */
class AbstractPostgresTestSupportTest extends AbstractPostgresTest {

    @Test
    void startsTheSharedContainerOnTheSinglePinnedImage() {
        assertThat(IMAGE).endsWith(":16-alpine");
        assertThat(postgres.isRunning()).isTrue();
        assertThat(postgres.getDockerImageName()).isEqualTo(IMAGE);
    }

    @Test
    void handsOutAnEmptyDatabaseWithoutMigrations() throws Exception {
        assertThat(count("SELECT count(*) FROM information_schema.tables "
                + "WHERE table_schema = 'public'")).isZero();
        assertThat(count("SELECT count(*) FROM information_schema.tables "
                + "WHERE table_name = 'flyway_schema_history'")).isZero();
    }

    @Test
    void nextClassLifecycleKeepsTheContainerButGetsAnotherEmptyDatabase() throws Exception {
        final String containerId = postgres.getContainerId();
        final String firstDatabase = postgres.getDatabaseName();
        try (Connection conn = connect(); Statement st = conn.createStatement()) {
            st.execute("CREATE TABLE leaked_from_previous_class (id int)");
        }

        createFreshDatabase();

        assertThat(postgres.getContainerId()).isEqualTo(containerId);
        assertThat(postgres.getDatabaseName()).isNotEqualTo(firstDatabase);
        assertThat(count("SELECT count(*) FROM information_schema.tables "
                + "WHERE table_schema = 'public'")).isZero();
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
