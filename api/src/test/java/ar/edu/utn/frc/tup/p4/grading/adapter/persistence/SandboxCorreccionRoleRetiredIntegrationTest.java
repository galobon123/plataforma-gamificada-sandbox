package ar.edu.utn.frc.tup.p4.grading.adapter.persistence;

import ar.edu.utn.frc.tup.p4.AbstractPostgresMigrationTest;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Issue #220: the correction module was merged into the api, so the role V13
 * created for it ({@code sandbox_correccion}) is retired by V19, like V16 did with
 * {@code sandbox_worker}: it still exists (roles are cluster-wide) but cannot log
 * in and holds no privilege on grading_job. H2 has no roles: real Postgres.
 */
class SandboxCorreccionRoleRetiredIntegrationTest extends AbstractPostgresMigrationTest {

    private static final String ROLE = "sandbox_correccion";
    private static final String PASSWORD = "sandbox_correccion_password";
    private static final String TABLE = "grading_job";

    @Test
    void roleStillExistsButCannotLogIn() throws SQLException {
        try (Connection admin = adminConnection();
             PreparedStatement ps = admin.prepareStatement("SELECT rolcanlogin FROM pg_roles WHERE rolname = ?")) {
            ps.setString(1, ROLE);
            try (ResultSet rs = ps.executeQuery()) {
                assertThat(rs.next()).as("V13 creates the role and V19 keeps it").isTrue();
                assertThat(rs.getBoolean("rolcanlogin")).isFalse();
            }
        }
    }

    @Test
    void roleHoldsNoPrivilegeOnGradingJob() throws SQLException {
        try (Connection admin = adminConnection()) {
            for (String privilege : List.of("SELECT", "UPDATE")) {
                assertThat(privilege(admin, "SELECT has_any_column_privilege(?, ?, ?)", privilege))
                        .as("column-level %s on %s", privilege, TABLE)
                        .isFalse();
            }
            for (String privilege : List.of("SELECT", "INSERT", "UPDATE", "DELETE")) {
                assertThat(privilege(admin, "SELECT has_table_privilege(?, ?, ?)", privilege))
                        .as("table-level %s on %s", privilege, TABLE)
                        .isFalse();
            }
        }
    }

    @Test
    void loginAsTheRoleIsRejected() {
        assertThatThrownBy(() -> DriverManager.getConnection(postgres.getJdbcUrl(), ROLE, PASSWORD))
                .isInstanceOf(SQLException.class)
                .hasMessageContaining("not permitted to log in");
    }

    private static boolean privilege(final Connection admin, final String sql, final String privilege)
            throws SQLException {
        try (PreparedStatement ps = admin.prepareStatement(sql)) {
            ps.setString(1, ROLE);
            ps.setString(2, TABLE);
            ps.setString(3, privilege);
            try (ResultSet rs = ps.executeQuery()) {
                assertThat(rs.next()).isTrue();
                return rs.getBoolean(1);
            }
        }
    }

    private static Connection adminConnection() throws SQLException {
        return DriverManager.getConnection(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
    }
}
