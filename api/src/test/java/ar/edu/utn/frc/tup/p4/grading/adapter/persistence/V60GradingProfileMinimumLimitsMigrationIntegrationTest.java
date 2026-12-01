package ar.edu.utn.frc.tup.p4.grading.adapter.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.p4.AbstractPostgresMigrationTest;
import ar.edu.utn.frc.tup.p4.grading.domain.profile.GradingProfile;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * V60 gives each grading profile the minimum timeout and memory a {@code grading.yml} may ask for. The seeded
 * profiles are lifted to their measured minimums, the options lists drop what is below them, and the database
 * enforces the same invariants as {@link GradingProfile}.
 */
@SpringBootTest
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class V60GradingProfileMinimumLimitsMigrationIntegrationTest extends AbstractPostgresMigrationTest {

    private static final String IMAGE = "ghcr.io/x/y@sha256:" + "d".repeat(64);
    private static final String CARD_TYPES =
            "[{\"id\":\"class\",\"label\":\"Class\",\"selectors\":[{\"field\":\"classes\",\"label\":\"Class\","
                    + "\"format\":\"java-binary-name\",\"min\":1,\"max\":1}]}]";

    @Autowired
    private GradingProfileCatalogAdapter catalog;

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
    void seededProfilesCarryTheirMeasuredMinimums() {
        assertMinimums("java21-junit", 5, 256);
        assertMinimums("java21-spring", 40, 320);
        assertMinimums("node22-vitest", 5, 256);
        assertMinimums("dotnet10-mstest", 20, 256);
    }

    @Test
    void springOptionsNoLongerOfferWhatIsBelowTheMinimum() {
        final GradingProfile spring = catalog.find("java21-spring").orElseThrow();

        assertThat(spring.timeoutOptionsSec()).containsExactly(60);
        assertThat(spring.memoryOptionsMb()).containsExactly(512, 1024);
        assertThat(spring.defaultTimeoutSec()).isEqualTo(60);
        assertThat(spring.defaultMemoryMb()).isEqualTo(1024);
    }

    @Test
    void optionsOfTheOtherSeedsAreUnchanged() {
        assertThat(catalog.find("java21-junit").orElseThrow().timeoutOptionsSec()).containsExactly(10, 20, 30, 60, 120);
        assertThat(catalog.find("node22-vitest").orElseThrow().timeoutOptionsSec()).containsExactly(30, 60);
        assertThat(catalog.find("dotnet10-mstest").orElseThrow().timeoutOptionsSec()).containsExactly(30, 60);
    }

    @Test
    void aRowInsertedWithoutMinimumsKeepsTheGlobalFloors() {
        insert("no-minimums", "[10, 60]", "[256, 512]", 60, 512);

        final GradingProfile profile = catalog.find("no-minimums").orElseThrow();

        assertThat(profile.minTimeoutSec()).isEqualTo(GradingProfile.MIN_TIMEOUT_SEC);
        assertThat(profile.minMemoryMb()).isEqualTo(GradingProfile.MIN_MEMORY_MB);
    }

    @Test
    void theDatabaseRejectsAMinimumAboveTheDefault() {
        assertThatThrownBy(() -> insertWithMinimums("min-above-default-t", 61, 256, "[61]", "[256, 512]", 60, 512))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> insertWithMinimums("min-above-default-m", 10, 513, "[10, 60]", "[513]", 60, 512))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void theDatabaseRejectsAMinimumBelowTheGlobalFloor() {
        assertThatThrownBy(() -> insertWithMinimums("min-below-floor-t", 0, 256, "[10, 60]", "[256, 512]", 60, 512))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> insertWithMinimums("min-below-floor-m", 10, 255, "[10, 60]", "[256, 512]", 60, 512))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void theDatabaseRejectsAnOptionBelowTheMinimum() {
        assertThatThrownBy(() -> insertWithMinimums("opt-below-t", 30, 256, "[10, 30, 60]", "[256, 512]", 60, 512))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> insertWithMinimums("opt-below-m", 10, 320, "[10, 60]", "[256, 320, 512]", 60, 512))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT count(*) FROM grading_profile WHERE id IN ('opt-below-t', 'opt-below-m')", Integer.class))
                .isZero();
    }

    @Test
    void theDatabaseAcceptsMinimumsEqualToTheDefaults() {
        insertWithMinimums("min-equals-default", 60, 512, "[60]", "[512]", 60, 512);

        assertMinimums("min-equals-default", 60, 512);
    }

    private void assertMinimums(final String id, final int minTimeoutSec, final int minMemoryMb) {
        final GradingProfile profile = catalog.find(id).orElseThrow();
        assertThat(profile.minTimeoutSec()).as("%s min timeout", id).isEqualTo(minTimeoutSec);
        assertThat(profile.minMemoryMb()).as("%s min memory", id).isEqualTo(minMemoryMb);
        final Map<String, Object> row = jdbcTemplate.queryForMap(
                "SELECT min_timeout_sec, min_memory_mb FROM grading_profile WHERE id = ?", id);
        assertThat(row).containsEntry("min_timeout_sec", minTimeoutSec).containsEntry("min_memory_mb", minMemoryMb);
    }

    private void insert(final String id, final String timeoutOptions,
                        final String memoryOptions, final int defaultTimeout, final int defaultMemory) {
        jdbcTemplate.update("INSERT INTO grading_profile (id, display_name, active, image, cpus, pids,"
                        + " default_timeout_sec, default_memory_mb, max_timeout_sec, max_memory_mb,"
                        + " timeout_options_sec, memory_options_mb, card_types)"
                        + " VALUES (?, ?, TRUE, ?, 1, 64, ?, ?, ?, ?, ?::jsonb, ?::jsonb, ?::jsonb)",
                id, id, IMAGE, defaultTimeout, defaultMemory, defaultTimeout, defaultMemory * 2,
                timeoutOptions, memoryOptions, CARD_TYPES);
    }

    private void insertWithMinimums(final String id, final int minTimeout, final int minMemory,
                                    final String timeoutOptions, final String memoryOptions,
                                    final int defaultTimeout, final int defaultMemory) {
        jdbcTemplate.update("INSERT INTO grading_profile (id, display_name, active, image, cpus, pids,"
                        + " min_timeout_sec, min_memory_mb,"
                        + " default_timeout_sec, default_memory_mb, max_timeout_sec, max_memory_mb,"
                        + " timeout_options_sec, memory_options_mb, card_types)"
                        + " VALUES (?, ?, TRUE, ?, 1, 64, ?, ?, ?, ?, ?, ?, ?::jsonb, ?::jsonb, ?::jsonb)",
                id, id, IMAGE, minTimeout, minMemory, defaultTimeout, defaultMemory, defaultTimeout,
                defaultMemory * 2, timeoutOptions, memoryOptions, CARD_TYPES);
    }
}
