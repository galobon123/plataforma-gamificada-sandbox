package ar.edu.utn.frc.tup.p4.executions.adapter.persistence;

import ar.edu.utn.frc.tup.p4.AbstractPostgresMigrationTest;
import org.junit.jupiter.api.Test;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Checks against a real Postgres that, after every migration, the legacy
 * database role {@code sandbox_worker} (created by V6) can no longer log in
 * and holds no table privileges (V16). H2 has no roles, so this follows the
 * Testcontainers pattern of {@code SpringDataOutboxRepositoryIntegrationTest}.
 *
 * <p>The role is cluster-level and V16 is a no-op when it is absent, so every
 * assertion about the role is conditional on its existence.</p>
 */
class SandboxWorkerRoleRetiredIntegrationTest extends AbstractPostgresMigrationTest {

    private static final String WORKER_ROLE = "sandbox_worker";
    private static final String WORKER_PASSWORD = "sandbox_worker_password";
    private static final List<String> LEGACY_TABLES = List.of("executions", "outbox_messages", "execution_files");
    private static final List<String> TABLE_PRIVILEGES = List.of("SELECT", "INSERT", "UPDATE", "DELETE");

    @Test
    void roleCannotLogInAnymore() throws SQLException {
        if (!roleExists()) {
            return;
        }

        try (Connection admin = adminConnection();
             PreparedStatement ps = admin.prepareStatement(
                     "SELECT rolcanlogin FROM pg_roles WHERE rolname = ?")) {
            ps.setString(1, WORKER_ROLE);
            try (ResultSet rs = ps.executeQuery()) {
                assertThat(rs.next()).isTrue();
                assertThat(rs.getBoolean("rolcanlogin")).isFalse();
            }
        }
    }

    @Test
    void roleHasNoPrivilegesOnLegacyTables() throws SQLException {
        if (!roleExists()) {
            return;
        }

        try (Connection admin = adminConnection();
             PreparedStatement ps = admin.prepareStatement("SELECT has_table_privilege(?, ?, ?)")) {
            for (String table : LEGACY_TABLES) {
                for (String privilege : TABLE_PRIVILEGES) {
                    ps.setString(1, WORKER_ROLE);
                    ps.setString(2, table);
                    ps.setString(3, privilege);
                    try (ResultSet rs = ps.executeQuery()) {
                        assertThat(rs.next()).isTrue();
                        assertThat(rs.getBoolean(1))
                                .as("%s on %s", privilege, table)
                                .isFalse();
                    }
                }
            }
        }
    }

    @Test
    void loginAsRoleIsRejected() throws SQLException {
        if (!roleExists()) {
            return;
        }

        assertThatThrownBy(() -> DriverManager.getConnection(
                postgres.getJdbcUrl(), WORKER_ROLE, WORKER_PASSWORD))
                .isInstanceOf(SQLException.class);
    }

    private static boolean roleExists() throws SQLException {
        try (Connection admin = adminConnection();
             PreparedStatement ps = admin.prepareStatement("SELECT 1 FROM pg_roles WHERE rolname = ?")) {
            ps.setString(1, WORKER_ROLE);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next();
            }
        }
    }

    private static Connection adminConnection() throws SQLException {
        return DriverManager.getConnection(
                postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
    }
}
