package ar.edu.utn.frc.tup.p4.security.agent.jobtoken;

import ar.edu.utn.frc.tup.p4.AbstractPostgresMigrationTest;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Verifies that Flyway creates the agent_job_token table, its columns and indexes.
 */
class JobTokenMigrationIntegrationTest extends AbstractPostgresMigrationTest {

    private static JdbcTemplate jdbc;

    @BeforeAll
    static void init() {
        jdbc = new JdbcTemplate(new DriverManagerDataSource(
                postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword()));
    }

    @Test
    void createsTheColumnsWithTheExpectedTypesAndNullability() {
        final Map<String, String> columns = new java.util.HashMap<>();
        jdbc.queryForList("SELECT column_name, data_type, is_nullable FROM information_schema.columns "
                + "WHERE table_name = 'agent_job_token'").forEach(row -> columns.put(
                (String) row.get("column_name"), row.get("data_type") + "/" + row.get("is_nullable")));

        assertThat(columns).containsOnly(
                Map.entry("jti", "uuid/NO"),
                Map.entry("job_id", "bigint/NO"),
                Map.entry("issued_at", "timestamp with time zone/NO"),
                Map.entry("expires_at", "timestamp with time zone/NO"),
                Map.entry("used_at", "timestamp with time zone/YES"),
                Map.entry("revoked_at", "timestamp with time zone/YES"));
    }

    @Test
    void jtiIsThePrimaryKey() {
        final List<String> pk = jdbc.queryForList("SELECT a.attname FROM pg_index i JOIN pg_attribute a "
                + "ON a.attrelid = i.indrelid AND a.attnum = ANY(i.indkey) "
                + "WHERE i.indrelid = 'agent_job_token'::regclass AND i.indisprimary", String.class);
        assertThat(pk).containsExactly("jti");
    }

    @Test
    void createsAPartialIndexOnJobIdForLiveTokensAndAnIndexOnExpiresAt() {
        final List<String> defs = jdbc.queryForList(
                "SELECT indexdef FROM pg_indexes WHERE tablename = 'agent_job_token'", String.class);

        assertThat(defs).anySatisfy(def -> assertThat(def).contains("(job_id)")
                .contains("used_at IS NULL").contains("revoked_at IS NULL"));
        assertThat(defs).anySatisfy(def -> assertThat(def).contains("(expires_at)").doesNotContain("WHERE"));
    }

    @Test
    void rejectsAnExpiryNotAfterTheIssueInstant() {
        final Timestamp now = Timestamp.from(Instant.now());
        assertThatThrownBy(() -> jdbc.update("INSERT INTO agent_job_token (jti, job_id, issued_at, expires_at) "
                + "VALUES (?, 1, ?, ?)", UUID.randomUUID(), now, now))
                .isInstanceOf(DataIntegrityViolationException.class);
    }
}
