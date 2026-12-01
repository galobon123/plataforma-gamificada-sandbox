package ar.edu.utn.frc.tup.p4.grading.adapter.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.p4.AbstractPostgresMigrationTest;
import ar.edu.utn.frc.tup.p4.grading.domain.profile.CardSelector;
import ar.edu.utn.frc.tup.p4.grading.domain.profile.CardType;
import ar.edu.utn.frc.tup.p4.grading.domain.profile.GradingProfile;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.List;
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
 * V54 seeds the {@code java21-spring} grading profile. The row is read back through the real catalog
 * adapter, so the domain invariants of {@link GradingProfile} and {@link CardSelector} are exercised.
 */
@SpringBootTest
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class V54JavaSpringProfileMigrationIntegrationTest extends AbstractPostgresMigrationTest {

    private static final String PROFILE_ID = "java21-spring";
    private static final String MIGRATION = "db/migration/V54__add_java21_spring_grading_profile.sql";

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
    void seedsTheActiveProfileWithTheApprovedLimitsAndAPinnedImage() {
        final GradingProfile profile = catalog.find(PROFILE_ID).orElseThrow();

        assertThat(profile.displayName()).isEqualTo("Java 21 + Spring Boot");
        assertThat(profile.active()).isTrue();
        assertThat(profile.image()).matches("^.+@sha256:[0-9a-f]{64}$");
        assertThat(profile.image()).isEqualTo("ghcr.io/2026-p4-be/sandbox-java21-spring@sha256:"
                + "d3436031fe07613f945d56f68b8b3ad0e4be964cc73a84c6ec197ebc180d8545");
        assertThat(profile.desktopToolchainImage()).isNull();
        assertThat(profile.cpus()).isEqualByComparingTo(new BigDecimal("2.00"));
        assertThat(profile.pids()).isEqualTo(512);
        assertThat(profile.defaultTimeoutSec()).isEqualTo(60);
        assertThat(profile.maxTimeoutSec()).isEqualTo(60);
        assertThat(profile.timeoutOptionsSec()).containsExactly(60);
        assertThat(profile.defaultMemoryMb()).isEqualTo(1024);
        assertThat(profile.maxMemoryMb()).isEqualTo(1024);
        assertThat(profile.memoryOptionsMb()).containsExactly(512, 1024);
    }

    @Test
    void seedsTheSingleFullClassCardType() {
        final GradingProfile profile = catalog.find(PROFILE_ID).orElseThrow();

        assertThat(profile.cardTypes()).containsExactly(
                new CardType("class", "Clase completa", List.of(
                        new CardSelector("classes", "Clase", CardSelector.JAVA_BINARY_NAME, 1, 1))));
    }

    @Test
    void rerunningTheMigrationLeavesASingleUnchangedRow() throws Exception {
        final String sql = StreamUtils.copyToString(
                new ClassPathResource(MIGRATION).getInputStream(), StandardCharsets.UTF_8);

        jdbcTemplate.execute(sql);
        jdbcTemplate.execute(sql);

        assertThat(jdbcTemplate.queryForObject(
                "SELECT count(*) FROM grading_profile WHERE id = ?", Integer.class, PROFILE_ID)).isEqualTo(1);
        assertThat(catalog.find(PROFILE_ID).orElseThrow().pids()).isEqualTo(512);
    }
}
