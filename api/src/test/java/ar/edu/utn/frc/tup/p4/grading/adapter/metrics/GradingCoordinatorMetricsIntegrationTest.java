package ar.edu.utn.frc.tup.p4.grading.adapter.metrics;

import ar.edu.utn.frc.tup.p4.AbstractPostgresMigrationTest;
import ar.edu.utn.frc.tup.p4.executions.domain.GradingJobState;
import io.micrometer.core.instrument.MeterRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Integration test verifying that {@link GradingCoordinatorMetrics} is registered
 * in the Spring context and queries real PostgreSQL database rows.
 */
@SpringBootTest
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class GradingCoordinatorMetricsIntegrationTest extends AbstractPostgresMigrationTest {

    private static final String SHA = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa";

    @Autowired
    private GradingCoordinatorMetrics metrics;

    @Autowired
    private MeterRegistry meterRegistry;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @DynamicPropertySource
    static void datasourceProperties(final DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
        registry.add("spring.datasource.driverClassName", () -> "org.postgresql.Driver");
        registry.add("spring.jpa.database-platform", () -> "org.hibernate.dialect.PostgreSQLDialect");
        registry.add("spring.jpa.hibernate.ddl-auto", () -> "validate");
        registry.add("spring.jpa.defer-datasource-initialization", () -> "false");
    }

    @Test
    void registersMetersInSpringApplicationContext() {
        assertThat(metrics).isNotNull();

        for (GradingJobState state : GradingJobState.values()) {
            assertThat(meterRegistry.get("grading.jobs")
                    .tag("state", state.name())
                    .gauge()).isNotNull();
        }

        assertThat(meterRegistry.get("grading.jobs.oldest.pending.age.seconds").gauge()).isNotNull();
        assertThat(meterRegistry.get("grading.download.failures").counter()).isNotNull();

        for (String status : java.util.List.of("COMPLETED", "TIMEOUT", "MEMORY_LIMIT", "INTERNAL_ERROR")) {
            assertThat(meterRegistry.get("grading.jobs.queue.duration")
                    .tag("status", status)
                    .timer()).isNotNull();
            assertThat(meterRegistry.get("grading.jobs.execution.duration")
                    .tag("status", status)
                    .timer()).isNotNull();
        }
    }

    @Test
    void gaugesReadRealPostgresDatabase() {
        insertJob("PENDING");
        insertJob("PENDING");
        insertJob("RUNNING");

        double pendingCount = meterRegistry.get("grading.jobs")
                .tag("state", "PENDING")
                .gauge()
                .value();
        double runningCount = meterRegistry.get("grading.jobs")
                .tag("state", "RUNNING")
                .gauge()
                .value();
        double completedCount = meterRegistry.get("grading.jobs")
                .tag("state", "COMPLETED")
                .gauge()
                .value();

        assertThat(pendingCount).isGreaterThanOrEqualTo(2.0);
        assertThat(runningCount).isGreaterThanOrEqualTo(1.0);
        assertThat(completedCount).isGreaterThanOrEqualTo(0.0);

        double oldestPendingAge = meterRegistry.get("grading.jobs.oldest.pending.age.seconds")
                .gauge()
                .value();

        assertThat(oldestPendingAge).isGreaterThanOrEqualTo(0.0);
    }

    private void insertJob(final String state) {
        UUID executionId = UUID.randomUUID();
        jdbcTemplate.update(
                "INSERT INTO grading_job (organization_id, execution_id, attempt_id, source_repo, source_sha, "
                        + "tests_repo, tests_sha, tests_path, profile_id, state, pipeline_target_id) "
                        + "VALUES ('11111111-1111-4111-8111-111111111111', ?::uuid, ?, 'owner/app', ?, 'owner/tests', ?, 'ej1', "
                        + "'java21-junit', ?, 1)",
                executionId, "attempt-" + executionId, SHA, SHA, state);
    }
}
