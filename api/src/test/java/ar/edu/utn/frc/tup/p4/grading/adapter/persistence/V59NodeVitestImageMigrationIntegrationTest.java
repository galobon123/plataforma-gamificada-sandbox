package ar.edu.utn.frc.tup.p4.grading.adapter.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.p4.AbstractPostgresMigrationTest;
import ar.edu.utn.frc.tup.p4.grading.domain.profile.GradingProfile;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.util.StreamUtils;

/**
 * V59 repoints the {@code node22-vitest} grading profile to the 1.2.0 image (Vitest 5.0.3 + jsdom 31.0.0) and changes
 * nothing else of the row.
 */
@SpringBootTest
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class V59NodeVitestImageMigrationIntegrationTest extends AbstractPostgresMigrationTest {

    private static final String PROFILE_ID = "node22-vitest";
    private static final String MIGRATION = "db/migration/V59__repoint_node22_vitest_profile_to_1_2_0.sql";
    private static final String IMAGE = "ghcr.io/2026-p4-be/sandbox-node22-vitest@sha256:"
            + "9e83472e3ebdf52c632d42f7ae7af3d46616eb91a20da9b53b90a1b802db7e93";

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
    void pointsTheProfileAtThePinnedOneTwoZeroImageWithItsToolVersion() {
        final GradingProfile profile = catalog.find(PROFILE_ID).orElseThrow();

        assertThat(profile.image()).isEqualTo(IMAGE);
        assertThat(profile.toolVersion()).isEqualTo("vitest 5.0.3, jsdom 31.0.0, typescript 5.9.3");
    }

    @Test
    void keepsTheLimitsAndOptionsOfTheRow() {
        final GradingProfile profile = catalog.find(PROFILE_ID).orElseThrow();

        assertThat(profile.active()).isTrue();
        assertThat(profile.cpus()).isEqualByComparingTo(new BigDecimal("2.00"));
        assertThat(profile.pids()).isEqualTo(256);
        assertThat(profile.timeoutOptionsSec()).containsExactly(30, 60);
        assertThat(profile.memoryOptionsMb()).containsExactly(512, 1024);
    }

    @Test
    void rerunningTheMigrationLeavesTheSameSingleRow() throws Exception {
        final String sql = StreamUtils.copyToString(
                new ClassPathResource(MIGRATION).getInputStream(), StandardCharsets.UTF_8);

        jdbcTemplate.execute(sql);

        assertThat(jdbcTemplate.queryForObject(
                "SELECT count(*) FROM grading_profile WHERE id = ?", Integer.class, PROFILE_ID)).isEqualTo(1);
        assertThat(catalog.find(PROFILE_ID).orElseThrow().image()).isEqualTo(IMAGE);
    }
}
