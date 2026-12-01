package ar.edu.utn.frc.tup.p4;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Pins the contract of {@link AbstractPostgresMigrationTest}: one PostgreSQL
 * image, already migrated with the production Flyway scripts when the first
 * test of a subclass runs.
 */
class AbstractPostgresMigrationTestSupportTest extends AbstractPostgresMigrationTest {

    @Test
    void usesTheSinglePinnedImage() {
        assertThat(IMAGE).endsWith(":16-alpine");
        assertThat(postgres.isRunning()).isTrue();
        assertThat(postgres.getDockerImageName()).isEqualTo(IMAGE);
    }

    @Test
    void migratesBeforeTheFirstTest() throws Exception {
        try (Connection conn = DriverManager.getConnection(
                postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
                Statement st = conn.createStatement();
                ResultSet rs = st.executeQuery(
                        "SELECT count(*) FROM flyway_schema_history WHERE success")) {
            rs.next();
            assertThat(rs.getInt(1)).isPositive();
        }
    }
}
