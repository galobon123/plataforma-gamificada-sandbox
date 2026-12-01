package ar.edu.utn.frc.tup.p4.grading.adapter.persistence;

import ar.edu.utn.frc.tup.p4.AbstractPostgresTest;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import ar.edu.utn.frc.tup.p4.grading.domain.profile.GradingProfileTestFixtures;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationVersion;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.math.BigDecimal;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Migration test for V21__create_grading_profile_catalog.sql.
 */
class V21GradingProfileCatalogMigrationIntegrationTest extends AbstractPostgresTest {

    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    private static final String SEED_IMAGE =
            "ghcr.io/lautarogperez/ms-sandbox-java21-runner@sha256:"
                    + "5accafed554b9e1dc3a8e88c3fdc935a2d3c3dbad90fdefdf494950571cccc65";

    private static final String VALID_TIMEOUT_OPTIONS = "[10, 20, 30, 60, 120]";
    private static final String VALID_MEMORY_OPTIONS = "[256, 512, 1024]";
    private static final String VALID_CARD_TYPES =
            "[{\"id\":\"methods\",\"label\":\"Métodos específicos de una clase\",\"selectors\":[{\"field\":\"classes\","
                    + "\"label\":\"Clase\",\"format\":\"java-binary-name\",\"min\":1,\"max\":1},{\"field\":\"methods\","
                    + "\"label\":\"Métodos\",\"format\":\"java-identifier\",\"min\":1,\"max\":100}]},"
                    + "{\"id\":\"class\",\"label\":\"Clase completa\",\"selectors\":[{\"field\":\"classes\","
                    + "\"label\":\"Clase\",\"format\":\"java-binary-name\",\"min\":1,\"max\":1}]}]";

    private JdbcTemplate jdbcTemplate() {
        final DriverManagerDataSource ds = new DriverManagerDataSource(
                postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
        return new JdbcTemplate(ds);
    }

    @Test
    void migratesOnTopOfV20AndVerifiesSeedAndConstraints() throws Exception {
        // 0. Start from an empty database so the V20 -> V21 path is always exercised, whatever the test order
        Flyway.configure()
                .dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
                .cleanDisabled(false)
                .load()
                .clean();

        // 1. Migrate up to V20
        Flyway.configure()
                .dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
                .target(MigrationVersion.fromVersion("20"))
                .load()
                .migrate();

        // 2. Migrate to V21
        Flyway.configure()
                .dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
                .load()
                .migrate();

        final JdbcTemplate jdbcTemplate = jdbcTemplate();

        // 3. Verify seed row java21-junit exists with exact values
        final Map<String, Object> row = jdbcTemplate.queryForMap(
                "SELECT id, display_name, active, image, desktop_toolchain_image, desktop_alignment_note, cpus, pids, "
                        + "default_timeout_sec, default_memory_mb, max_timeout_sec, max_memory_mb, "
                        + "timeout_options_sec::text AS timeout_opts, memory_options_mb::text AS mem_opts, "
                        + "card_types::text AS card_types_json, created_at, updated_at "
                        + "FROM grading_profile WHERE id = 'java21-junit'"
        );

        assertThat(row.get("id")).isEqualTo(GradingProfileTestFixtures.SEED.id());
        assertThat(row.get("display_name")).isEqualTo(GradingProfileTestFixtures.SEED.displayName());
        assertThat(row.get("active")).isEqualTo(GradingProfileTestFixtures.SEED.active());
        assertThat(row.get("image")).isEqualTo(GradingProfileTestFixtures.SEED.image());
        assertThat(row.get("desktop_toolchain_image")).isEqualTo(GradingProfileTestFixtures.SEED.desktopToolchainImage());
        assertThat(row.get("desktop_alignment_note")).isEqualTo(
                "The grading image and the desktop toolchain differ; "
                        + "see decision 2 in doc-sandbox/arquitectura/02-arquitectura.md.");
        assertThat(new BigDecimal(row.get("cpus").toString())).isEqualByComparingTo(GradingProfileTestFixtures.SEED.cpus());
        assertThat(((Number) row.get("pids")).intValue()).isEqualTo(GradingProfileTestFixtures.SEED.pids());
        assertThat(((Number) row.get("default_timeout_sec")).intValue()).isEqualTo(GradingProfileTestFixtures.SEED.defaultTimeoutSec());
        assertThat(((Number) row.get("default_memory_mb")).intValue()).isEqualTo(GradingProfileTestFixtures.SEED.defaultMemoryMb());
        assertThat(((Number) row.get("max_timeout_sec")).intValue()).isEqualTo(GradingProfileTestFixtures.SEED.maxTimeoutSec());
        assertThat(((Number) row.get("max_memory_mb")).intValue()).isEqualTo(GradingProfileTestFixtures.SEED.maxMemoryMb());

        final JsonNode actualTimeoutOpts = OBJECT_MAPPER.readTree(row.get("timeout_opts").toString());
        final JsonNode expectedTimeoutOpts = OBJECT_MAPPER.readTree(VALID_TIMEOUT_OPTIONS);
        assertThat(actualTimeoutOpts).isEqualTo(expectedTimeoutOpts);

        final JsonNode actualMemOpts = OBJECT_MAPPER.readTree(row.get("mem_opts").toString());
        final JsonNode expectedMemOpts = OBJECT_MAPPER.readTree(VALID_MEMORY_OPTIONS);
        assertThat(actualMemOpts).isEqualTo(expectedMemOpts);

        final JsonNode actualCardTypes = OBJECT_MAPPER.readTree(row.get("card_types_json").toString());
        final JsonNode expectedCardTypes = OBJECT_MAPPER.readTree(VALID_CARD_TYPES);
        assertThat(actualCardTypes).isEqualTo(expectedCardTypes);

        assertThat(row.get("created_at")).isNotNull();
        assertThat(row.get("updated_at")).isNotNull();

        // 4. Verify each constraint violation
        // Duplicate id
        assertThatThrownBy(() -> insertProfile(jdbcTemplate, "java21-junit", "Duplicate", true, SEED_IMAGE,
                "2", 512, 120, 1024, 120, 1024, VALID_TIMEOUT_OPTIONS, VALID_MEMORY_OPTIONS, VALID_CARD_TYPES))
                .isInstanceOf(DataIntegrityViolationException.class);

        // Uppercase id (chk_grading_profile_id)
        assertThatThrownBy(() -> insertProfile(jdbcTemplate, "JAVA21-JUNIT", "Uppercase", true, SEED_IMAGE,
                "2", 512, 120, 1024, 120, 1024, VALID_TIMEOUT_OPTIONS, VALID_MEMORY_OPTIONS, VALID_CARD_TYPES))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("chk_grading_profile_id");

        // Image without digest (chk_grading_profile_image)
        assertThatThrownBy(() -> insertProfile(jdbcTemplate, "profile-bad-img", "Bad Img", true, "ghcr.io/org/runner:latest",
                "2", 512, 120, 1024, 120, 1024, VALID_TIMEOUT_OPTIONS, VALID_MEMORY_OPTIONS, VALID_CARD_TYPES))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("chk_grading_profile_image");

        // cpus = 0 (chk_grading_profile_cpus)
        assertThatThrownBy(() -> insertProfile(jdbcTemplate, "profile-bad-cpu", "Bad CPU", true, SEED_IMAGE,
                "0", 512, 120, 1024, 120, 1024, VALID_TIMEOUT_OPTIONS, VALID_MEMORY_OPTIONS, VALID_CARD_TYPES))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("chk_grading_profile_cpus");

        // pids = 0 (chk_grading_profile_pids)
        assertThatThrownBy(() -> insertProfile(jdbcTemplate, "profile-bad-pids", "Bad PIDs", true, SEED_IMAGE,
                "2", 0, 120, 1024, 120, 1024, VALID_TIMEOUT_OPTIONS, VALID_MEMORY_OPTIONS, VALID_CARD_TYPES))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("chk_grading_profile_pids");

        // default above max timeout (chk_grading_profile_timeouts)
        assertThatThrownBy(() -> insertProfile(jdbcTemplate, "profile-bad-timeout", "Bad Timeout", true, SEED_IMAGE,
                "2", 512, 121, 1024, 120, 1024, VALID_TIMEOUT_OPTIONS, VALID_MEMORY_OPTIONS, VALID_CARD_TYPES))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("chk_grading_profile_timeouts");

        // max_timeout_sec = 3601 (chk_grading_profile_timeouts)
        assertThatThrownBy(() -> insertProfile(jdbcTemplate, "profile-max-timeout", "Max Timeout", true, SEED_IMAGE,
                "2", 512, 120, 1024, 3601, 1024, VALID_TIMEOUT_OPTIONS, VALID_MEMORY_OPTIONS, VALID_CARD_TYPES))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("chk_grading_profile_timeouts");

        // card_types not an array (chk_grading_profile_json)
        assertThatThrownBy(() -> insertProfile(jdbcTemplate, "profile-bad-card", "Bad Cards", true, SEED_IMAGE,
                "2", 512, 120, 1024, 120, 1024, VALID_TIMEOUT_OPTIONS, VALID_MEMORY_OPTIONS, "{\"not\":\"an-array\"}"))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("chk_grading_profile_json");

        // default above max memory (chk_grading_profile_memory)
        assertThatThrownBy(() -> insertProfile(jdbcTemplate, "profile-bad-memory", "Bad Memory", true, SEED_IMAGE,
                "2", 512, 120, 2048, 120, 1024, VALID_TIMEOUT_OPTIONS, VALID_MEMORY_OPTIONS, VALID_CARD_TYPES))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("chk_grading_profile_memory");

        // max_memory_mb = 65537 (chk_grading_profile_memory)
        assertThatThrownBy(() -> insertProfile(jdbcTemplate, "profile-max-memory", "Max Memory", true, SEED_IMAGE,
                "2", 512, 120, 1024, 120, 65537, VALID_TIMEOUT_OPTIONS, VALID_MEMORY_OPTIONS, VALID_CARD_TYPES))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("chk_grading_profile_memory");

        // max_memory_mb = 65536 works
        insertProfile(jdbcTemplate, "profile-valid-max-mem", "Valid Max Memory", true, SEED_IMAGE,
                "2", 512, 120, 1024, 120, 65536, VALID_TIMEOUT_OPTIONS, VALID_MEMORY_OPTIONS, VALID_CARD_TYPES);
        final Integer maxMemCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM grading_profile WHERE id = 'profile-valid-max-mem'", Integer.class);
        assertThat(maxMemCount).isEqualTo(1);

        // desktop toolchain image without digest (chk_grading_profile_toolchain)
        assertThatThrownBy(() -> jdbcTemplate.update(
                "INSERT INTO grading_profile (id, display_name, active, image, desktop_toolchain_image, cpus, pids,"
                        + " default_timeout_sec, default_memory_mb, max_timeout_sec, max_memory_mb,"
                        + " timeout_options_sec, memory_options_mb, card_types)"
                        + " VALUES ('profile-bad-tool', 'Bad Toolchain', TRUE, ?, ?, 2, 512, 120, 1024, 120, 1024,"
                        + " CAST(? AS jsonb), CAST(? AS jsonb), CAST(? AS jsonb))",
                SEED_IMAGE, "ghcr.io/org/desktop:latest", VALID_TIMEOUT_OPTIONS, VALID_MEMORY_OPTIONS,
                VALID_CARD_TYPES))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("chk_grading_profile_toolchain");
    }

    @Test
    void migratesFromScratch() {
        // Clean database and migrate from 0 to latest
        Flyway.configure()
                .dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
                .cleanDisabled(false)
                .load()
                .clean();

        Flyway.configure()
                .dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
                .load()
                .migrate();

        final JdbcTemplate jdbcTemplate = jdbcTemplate();
        final Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM grading_profile WHERE id = 'java21-junit'", Integer.class);
        assertThat(count).isEqualTo(1);
    }

    private void insertProfile(final JdbcTemplate jdbcTemplate, final String id, final String displayName,
                               final boolean active, final String image, final String cpus, final int pids,
                               final int defaultTimeoutSec, final int defaultMemoryMb,
                               final int maxTimeoutSec, final int maxMemoryMb,
                               final String timeoutOptions, final String memoryOptions,
                               final String cardTypes) {
        jdbcTemplate.update(
                "INSERT INTO grading_profile (id, display_name, active, image, desktop_toolchain_image, desktop_alignment_note, "
                        + "cpus, pids, default_timeout_sec, default_memory_mb, max_timeout_sec, max_memory_mb, "
                        + "timeout_options_sec, memory_options_mb, card_types) "
                        + "VALUES (?, ?, ?, ?, NULL, NULL, ?::numeric, ?, ?, ?, ?, ?, ?::jsonb, ?::jsonb, ?::jsonb)",
                id, displayName, active, image, cpus, pids, defaultTimeoutSec, defaultMemoryMb,
                maxTimeoutSec, maxMemoryMb, timeoutOptions, memoryOptions, cardTypes);
    }
}
