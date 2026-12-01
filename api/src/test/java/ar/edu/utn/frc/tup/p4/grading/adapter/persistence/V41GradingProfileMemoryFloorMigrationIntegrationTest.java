package ar.edu.utn.frc.tup.p4.grading.adapter.persistence;

import ar.edu.utn.frc.tup.p4.AbstractPostgresTest;
import ar.edu.utn.frc.tup.p4.grading.domain.port.GradingProfileCatalog;
import ar.edu.utn.frc.tup.p4.grading.domain.profile.GradingProfile;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationVersion;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.sql.SQLException;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Migration test for V41__raise_grading_profile_memory_floor.sql (#549): profiles created before the 256 MB floor are
 * lifted to it so {@code GradingProfileCatalogAdapter} can still build every row.
 */
@SpringBootTest
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class V41GradingProfileMemoryFloorMigrationIntegrationTest extends AbstractPostgresTest {

    private static final String CARD_TYPES =
            "[{\"id\":\"class\",\"label\":\"Class\",\"selectors\":[{\"field\":\"classes\","
                    + "\"label\":\"Class\",\"format\":\"java-binary-name\",\"min\":1,\"max\":1}]}]";

    @Autowired
    private GradingProfileCatalog catalog;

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

    @BeforeAll
    static void migrateAroundTheLegacyRows() throws SQLException {
        Flyway.configure()
                .dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
                .target(MigrationVersion.fromVersion("40"))
                .load()
                .migrate();

        final JdbcTemplate legacy = new JdbcTemplate(new DriverManagerDataSource(
                postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword()));
        insert(legacy, "legacy-small", 128, 512, "[128, 256, 512]");
        insert(legacy, "legacy-tiny", 100, 200, "[100, 200]");
        insert(legacy, "legacy-ok", 512, 1024, "[256, 512, 1024]");

        Flyway.configure()
                .dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
                .load()
                .migrate();
    }

    private static void insert(final JdbcTemplate jdbc, final String id, final int defaultMb, final int maxMb,
                               final String options) {
        jdbc.update("INSERT INTO grading_profile (id, display_name, active, image, cpus, pids, default_timeout_sec,"
                        + " default_memory_mb, max_timeout_sec, max_memory_mb, timeout_options_sec, memory_options_mb,"
                        + " card_types) VALUES (?, ?, TRUE, ?, 1, 64, 10, ?, 10, ?, CAST('[10]' AS jsonb),"
                        + " CAST(? AS jsonb), CAST(? AS jsonb))",
                id, id, "ghcr.io/test/runner@sha256:" + "a".repeat(64), defaultMb, maxMb, options, CARD_TYPES);
    }

    @Test
    void aProfileBelowTheFloorIsLiftedAndStillLoadsThroughTheAdapter() {
        final GradingProfile profile = catalog.find("legacy-small").orElseThrow();

        assertThat(profile.defaultMemoryMb()).isEqualTo(256);
        assertThat(profile.maxMemoryMb()).isEqualTo(512);
        assertThat(profile.memoryOptionsMb()).containsExactly(256, 512);
    }

    @Test
    void optionsThatCollapseToTheFloorLeaveNoDuplicatesAndTheMaxFollows() {
        final GradingProfile profile = catalog.find("legacy-tiny").orElseThrow();

        assertThat(profile.defaultMemoryMb()).isEqualTo(256);
        assertThat(profile.maxMemoryMb()).isEqualTo(256);
        assertThat(profile.memoryOptionsMb()).containsExactly(256);
    }

    @Test
    void aProfileAlreadyAboveTheFloorIsUntouchedAndFindActiveBuildsEveryRow() {
        final GradingProfile profile = catalog.find("legacy-ok").orElseThrow();

        assertThat(profile.memoryOptionsMb()).containsExactly(256, 512, 1024);
        assertThat(catalog.findActive()).extracting(GradingProfile::id)
                .contains("java21-junit", "legacy-small", "legacy-tiny", "legacy-ok");
    }

    @Test
    void theDatabaseNowRejectsMemoryBelowTheFloorLikeTheDomain() {
        assertThatThrownBy(() -> insert(jdbcTemplate, "too-small", 128, 128, "[128]"))
                .isInstanceOf(DataIntegrityViolationException.class);
    }
}
