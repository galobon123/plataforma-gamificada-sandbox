package ar.edu.utn.frc.tup.p4.executions.adapter.persistence;

import ar.edu.utn.frc.tup.p4.AbstractPostgresTest;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.FlywayException;
import org.flywaydb.core.api.MigrationVersion;
import org.flywaydb.core.api.configuration.FluentConfiguration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Integration test for {@code V30__update_published_outbox_messages_status.sql}
 * (Fix A6-005).
 */
class V30OutboxMessagesPublishedStatusMigrationIntegrationTest extends AbstractPostgresTest {

    private JdbcTemplate jdbcTemplate;

    @BeforeEach
    void setUp() {
        jdbcTemplate = new JdbcTemplate(new DriverManagerDataSource(
                postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword()));
    }

    @AfterEach
    void restoreLatestCleanSchema() {
        flyway(null).clean();
        flyway(null).migrate();
    }

    @Test
    void migratesPublishedOutboxMessagesToPublishedStatusWhilePreservingPending() {
        stageAtV27();

        final UUID executionId1 = insertExecution();
        final UUID executionId2 = insertExecution();
        final UUID executionId3 = insertExecution();

        final UUID publishedCompleted = UUID.randomUUID();
        final Instant publishedAt1 = Instant.parse("2026-10-18T10:00:00Z");
        insertOutboxRowAtV27(publishedCompleted, executionId1, "ExecutionCompleted", publishedAt1, "PENDING");

        final UUID pendingCompleted = UUID.randomUUID();
        insertOutboxRowAtV27(pendingCompleted, executionId2, "ExecutionCompleted", null, "PENDING");

        final UUID publishedHistorical = UUID.randomUUID();
        final Instant publishedAt2 = Instant.parse("2026-10-18T11:00:00Z");
        insertOutboxRowAtV27(publishedHistorical, executionId3, "WorkRequested", publishedAt2, "PENDING");

        final Flyway latestFlyway = flyway(null);
        latestFlyway.migrate();

        assertThat(getStatus(publishedCompleted)).isEqualTo("PUBLISHED");
        assertThat(getStatus(pendingCompleted)).isEqualTo("PENDING");
        assertThat(getStatus(publishedHistorical)).isEqualTo("PUBLISHED");
    }

    @Test
    void checkConstraintEnforcesAllowedStatuses() {
        flyway(null).migrate();

        final UUID invalidExecutionId = insertScopedExecution();
        final UUID invalidId = UUID.randomUUID();
        assertThatThrownBy(() -> jdbcTemplate.update(
                "INSERT INTO outbox_messages (organization_id, id, aggregate_id, aggregate_type, type, payload, status, created_at) "
                        + "VALUES ('11111111-1111-4111-8111-111111111111', ?, ?, 'Execution', 'ExecutionCompleted', '{}'::jsonb, ?, now())",
                invalidId, invalidExecutionId, "INVALID"))
                .isInstanceOf(DataIntegrityViolationException.class);

        final UUID pendingExecutionId = insertScopedExecution();
        final UUID pendingId = UUID.randomUUID();
        jdbcTemplate.update(
                "INSERT INTO outbox_messages (organization_id, id, aggregate_id, aggregate_type, type, payload, status, created_at) "
                        + "VALUES ('11111111-1111-4111-8111-111111111111', ?, ?, 'Execution', 'ExecutionCompleted', '{}'::jsonb, ?, now())",
                pendingId, pendingExecutionId, "PENDING");
        assertThat(getStatus(pendingId)).isEqualTo("PENDING");

        final UUID publishedExecutionId = insertScopedExecution();
        final UUID publishedId = UUID.randomUUID();
        jdbcTemplate.update(
                "INSERT INTO outbox_messages (organization_id, id, aggregate_id, aggregate_type, type, payload, status, "
                        + "created_at, published_at) "
                        + "VALUES ('11111111-1111-4111-8111-111111111111', ?, ?, 'Execution', 'ExecutionCompleted', '{}'::jsonb, ?, now(), now())",
                publishedId, publishedExecutionId, "PUBLISHED");
        assertThat(getStatus(publishedId)).isEqualTo("PUBLISHED");

        final UUID quarantinedExecutionId = insertScopedExecution();
        final UUID quarantinedId = UUID.randomUUID();
        jdbcTemplate.update(
                "INSERT INTO outbox_messages (organization_id, id, aggregate_id, aggregate_type, type, payload, status, created_at) "
                        + "VALUES ('11111111-1111-4111-8111-111111111111', ?, ?, 'Execution', 'ExecutionCompleted', '{}'::jsonb, ?, now())",
                quarantinedId, quarantinedExecutionId, "QUARANTINED");
        assertThat(getStatus(quarantinedId)).isEqualTo("QUARANTINED");
    }

    @Test
    void uniqueIndexExcludesStatusAndPreventsDuplicateAfterPublication() {
        flyway(null).migrate();

        final UUID executionId = insertScopedExecution();

        final UUID publishedId = UUID.randomUUID();
        jdbcTemplate.update(
                "INSERT INTO outbox_messages (organization_id, id, aggregate_id, aggregate_type, type, payload, status, "
                        + "created_at, published_at) VALUES ('11111111-1111-4111-8111-111111111111', ?, ?, 'Execution', 'ExecutionCompleted', "
                        + "'{}'::jsonb, 'PUBLISHED', now(), now())",
                publishedId, executionId);

        final UUID reinsertedId = UUID.randomUUID();
        assertThatThrownBy(() -> jdbcTemplate.update(
                "INSERT INTO outbox_messages (organization_id, id, aggregate_id, aggregate_type, type, payload, status, created_at) "
                        + "VALUES ('11111111-1111-4111-8111-111111111111', ?, ?, 'Execution', 'ExecutionCompleted', '{}'::jsonb, 'PENDING', now())",
                reinsertedId, executionId))
                .isInstanceOf(org.springframework.dao.DuplicateKeyException.class);

        final int affected = jdbcTemplate.update(
                "INSERT INTO outbox_messages (organization_id, id, aggregate_id, aggregate_type, type, payload, status, created_at) "
                        + "VALUES ('11111111-1111-4111-8111-111111111111', ?, ?, 'Execution', 'ExecutionCompleted', CAST('{}' AS jsonb), 'PENDING', now()) "
                        + "ON CONFLICT (aggregate_id, type, run_number) WHERE type = 'ExecutionCompleted' DO NOTHING",
                reinsertedId, executionId);

        assertThat(affected).isZero();

        final Integer totalRows = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM outbox_messages WHERE aggregate_id = ? AND type = 'ExecutionCompleted'",
                Integer.class, executionId);
        assertThat(totalRows).isEqualTo(1);
    }

    /**
     * Upgrade path of a database that applied the original V28 (the outbox one, renumbered to V30): its
     * constraint and unique index already exist, and the operator removed the stale V28 row from
     * flyway_schema_history so the V28 of the dispatch retry runs. V30 must not fail on what is there.
     */
    @Test
    void upgradesABaseThatAlreadyHasTheOriginalV28Effects() throws IOException {
        stageAtV27();
        try (var sql = getClass().getResourceAsStream("/db/migration/V30__update_published_outbox_messages_status.sql")) {
            jdbcTemplate.execute(new String(sql.readAllBytes(), StandardCharsets.UTF_8));
        }

        flyway(null).migrate();

        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM pg_constraint WHERE conname = 'chk_outbox_messages_status'",
                Integer.class)).isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM pg_indexes WHERE indexname = 'uq_outbox_execution_completed_aggregate_type_run'",
                Integer.class)).isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM information_schema.columns WHERE table_name = 'grading_job' "
                        + "AND column_name = 'dispatch_retry_count'", Integer.class)).isEqualTo(1);
    }

    /**
     * Real history of a base that applied the original V28 (outbox) and then V29: V28 was recorded with the
     * outbox description, so the dispatch retry V28 never ran. Deleting that row is not enough with the
     * default outOfOrder=false (V28 would be a resolved migration behind the applied V29); the operator
     * has to run the first start with outOfOrder enabled so V28 (dispatch retry) and V30 are applied.
     */
    @Test
    void upgradesABaseThatAlreadyAppliedTheOriginalV28AndV29() throws IOException {
        stageAtV27();
        executeResource("/db/migration/V30__update_published_outbox_messages_status.sql");
        recordAppliedMigration("28", "update published outbox messages status",
                "V28__update_published_outbox_messages_status.sql", 1);
        executeResource("/db/migration/V29__align_java21_runner_digest.sql");
        recordAppliedMigration("29", "align java21 runner digest", "V29__align_java21_runner_digest.sql",
                resolvedChecksum("29"));

        assertThatThrownBy(() -> flyway(null).migrate()).as("stale V28 row").isInstanceOf(FlywayException.class);

        jdbcTemplate.update("DELETE FROM flyway_schema_history WHERE version = '28' "
                + "AND description = 'update published outbox messages status'");
        assertThatThrownBy(() -> flyway(null).migrate()).as("row deleted, outOfOrder=false")
                .isInstanceOf(FlywayException.class)
                .hasMessageContaining("resolved migration not applied");

        flywayOutOfOrder().migrate();

        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM information_schema.columns WHERE table_name = 'grading_job' "
                        + "AND column_name = 'dispatch_retry_count'", Integer.class)).isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM flyway_schema_history WHERE version IN ('28', '30') AND success",
                Integer.class)).isEqualTo(2);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM pg_constraint WHERE conname = 'chk_outbox_messages_status'",
                Integer.class)).isEqualTo(1);
    }

    private void executeResource(final String path) throws IOException {
        try (var sql = getClass().getResourceAsStream(path)) {
            jdbcTemplate.execute(new String(sql.readAllBytes(), StandardCharsets.UTF_8));
        }
    }

    private static int resolvedChecksum(final String version) {
        for (var migration : flyway(null).info().pending()) {
            if (migration.getVersion().getVersion().equals(version)) {
                return migration.getChecksum();
            }
        }
        throw new IllegalStateException("No pending migration V" + version);
    }

    private void recordAppliedMigration(final String version, final String description, final String script,
                                        final int checksum) {
        jdbcTemplate.update("INSERT INTO flyway_schema_history (installed_rank, version, description, type, "
                + "script, checksum, installed_by, execution_time, success) "
                + "SELECT COALESCE(MAX(installed_rank), 0) + 1, ?, ?, 'SQL', ?, ?, current_user, 0, TRUE "
                + "FROM flyway_schema_history", version, description, script, checksum);
    }

    private static Flyway flywayOutOfOrder() {
        return Flyway.configure()
                .dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
                .locations("classpath:db/migration")
                .outOfOrder(true)
                .load();
    }

    private static Flyway flyway(final MigrationVersion target) {
        final FluentConfiguration configuration = Flyway.configure()
                .dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
                .locations("classpath:db/migration")
                .cleanDisabled(false);
        if (target != null) {
            configuration.target(target);
        }
        return configuration.load();
    }

    private static void stageAtV27() {
        flyway(null).clean();
        flyway(MigrationVersion.fromVersion("27")).migrate();
    }

    private UUID insertScopedExecution() {
        final UUID executionId = UUID.randomUUID();
        jdbcTemplate.update(
                "INSERT INTO executions (organization_id, id, profile_id, student_id, course_id, idempotency_key, "
                        + "status) VALUES ('11111111-1111-4111-8111-111111111111', ?, 'java21-junit', 'student-1', 'course-1', ?, 'COMPLETED')",
                executionId, "idem-" + executionId);
        return executionId;
    }

    private UUID insertExecution() {
        final UUID executionId = UUID.randomUUID();
        jdbcTemplate.update(
                "INSERT INTO executions (id, profile_id, student_id, course_id, idempotency_key, status) "
                        + "VALUES (?, 'java21-junit', 'student-1', 'course-1', ?, 'COMPLETED')",
                executionId, "idem-" + executionId);
        return executionId;
    }

    private void insertOutboxRowAtV27(
            final UUID id, final UUID aggregateId, final String type,
            final Instant publishedAt, final String status) {
        jdbcTemplate.update(
                "INSERT INTO outbox_messages (id, aggregate_id, aggregate_type, type, payload, status, "
                        + "created_at, published_at) VALUES (?, ?, 'Execution', ?, '{}'::jsonb, ?, now(), ?)",
                id, aggregateId, type, status,
                publishedAt == null ? null : Timestamp.from(publishedAt));
    }

    private String getStatus(final UUID outboxId) {
        return jdbcTemplate.queryForObject(
                "SELECT status FROM outbox_messages WHERE id = ?", String.class, outboxId);
    }
}
