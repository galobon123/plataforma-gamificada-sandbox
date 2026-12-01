package ar.edu.utn.frc.tup.p4.grading.adapter.persistence;

import ar.edu.utn.frc.tup.p4.AbstractPostgresMigrationTest;
import ar.edu.utn.frc.tup.p4.grading.domain.port.GradingProfileCatalog;
import ar.edu.utn.frc.tup.p4.grading.domain.profile.ToolSnapshot;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.annotation.Transactional;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;

import static ar.edu.utn.frc.tup.p4.testbuilder.GradingJobEntityTestBuilder.aGradingJobEntity;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * HU-12.3-T2 / V44: {@code grading_profile.tool_version} (seeded from the image VERSION file) and the nullable
 * {@code grading_job.tool_snapshot} JSONB, against the real Flyway schema with ddl-auto=validate.
 */
@SpringBootTest
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@Transactional
class V44ToolSnapshotMigrationIntegrationTest extends AbstractPostgresMigrationTest {

    private static final String IMAGE = "ghcr.io/test/runner@sha256:" + "c".repeat(64);

    @Autowired
    private GradingProfileCatalog catalog;

    @Autowired
    private GradingJobRepository jobs;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @PersistenceContext
    private EntityManager entityManager;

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

    private static String imageVersionFile() throws IOException {
        final Path fromModule = Path.of("..", "images", "java21-junit", "VERSION");
        final Path file = Files.exists(fromModule) ? fromModule : Path.of("images", "java21-junit", "VERSION");
        return Files.readString(file).trim();
    }

    @Test
    void theSeededProfileCarriesTheVersionOfItsImage() throws IOException {
        assertThat(catalog.find("java21-junit").orElseThrow().toolVersion()).isEqualTo(imageVersionFile());
    }

    @Test
    void theDatabaseRejectsABlankToolVersion() {
        assertThatThrownBy(() -> jdbcTemplate.update("UPDATE grading_profile SET tool_version = '  '"
                + " WHERE id = 'java21-junit'")).isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void aJobWithoutSnapshotReadsBackNull() {
        final GradingJobEntity job = aGradingJobEntity().withJobId(null).build();
        jobs.saveAndFlush(job);
        entityManager.clear();

        final GradingJobEntity reloaded = jobs.findById(job.getJobId()).orElseThrow();

        assertThat(reloaded.toolSnapshot()).isNull();
        assertThat(jdbcTemplate.queryForObject("SELECT tool_snapshot IS NULL FROM grading_job WHERE job_id = ?",
                Boolean.class, job.getJobId())).isTrue();
    }

    @Test
    void aSnapshotRoundTripsAsSnakeCaseJsonb() {
        final ToolSnapshot snapshot = new ToolSnapshot(IMAGE, "1.2.2", new BigDecimal("2.00"), 512, 120, 1024, 120, 1024);
        final GradingJobEntity job = aGradingJobEntity().withJobId(null).build();
        job.freezeToolSnapshot(snapshot);
        jobs.saveAndFlush(job);
        entityManager.clear();

        final GradingJobEntity reloaded = jobs.findById(job.getJobId()).orElseThrow();

        assertThat(reloaded.toolSnapshot()).isEqualTo(snapshot);
        assertThat(jdbcTemplate.queryForObject("SELECT tool_snapshot ->> 'tool_version' || ',' ||"
                        + " (tool_snapshot ->> 'timeout_sec') || ',' || (tool_snapshot ->> 'memory_mb')"
                        + " FROM grading_job WHERE job_id = ?", String.class, job.getJobId()))
                .isEqualTo("1.2.2,120,1024");
        assertThat(jdbcTemplate.queryForObject("SELECT (tool_snapshot ->> 'max_timeout_sec') || ',' ||"
                + " (tool_snapshot ->> 'max_memory_mb') FROM grading_job WHERE job_id = ?", String.class,
                job.getJobId())).isEqualTo("120,1024");
    }
}
