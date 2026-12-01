package ar.edu.utn.frc.tup.p4.grading.adapter.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.p4.AbstractPostgresMigrationTest;
import ar.edu.utn.frc.tup.p4.grading.domain.manifest.RunnerKind;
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
 * V58 seeds the {@code dotnet10-mstest} grading profile. The row is read back through the real catalog
 * adapter, so the domain invariants of {@link GradingProfile} and {@link CardSelector} are exercised.
 */
@SpringBootTest
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class V58DotnetMstestProfileMigrationIntegrationTest extends AbstractPostgresMigrationTest {

    private static final String PROFILE_ID = "dotnet10-mstest";
    private static final String MIGRATION = "db/migration/V58__seed_dotnet10_mstest_profile.sql";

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
    void seedsTheActiveProfileWithTheServerValuesAndAPinnedImage() {
        final GradingProfile profile = catalog.find(PROFILE_ID).orElseThrow();

        assertThat(profile.displayName()).isEqualTo(".NET 10 + MSTest");
        assertThat(profile.active()).isTrue();
        assertThat(profile.image()).isEqualTo("ghcr.io/2026-p4-be/sandbox-dotnet10-mstest@sha256:"
                + "0507b553dc3777219afdfbc4b8dd7848485da4d0781978bd80ea953c8198a722");
        assertThat(profile.desktopToolchainImage()).isEqualTo("ghcr.io/ramiroreyna421291/tpi-dotnet-desktop@sha256:"
                + "e8f811246fd1c9d05073993a3d64c6669fda9452171a0a4afd46470aaa5a6124");
        assertThat(profile.desktopAlignmentNote()).isNull();
        assertThat(profile.cpus()).isEqualByComparingTo(new BigDecimal("1.00"));
        assertThat(profile.pids()).isEqualTo(128);
        assertThat(profile.defaultTimeoutSec()).isEqualTo(60);
        assertThat(profile.maxTimeoutSec()).isEqualTo(60);
        assertThat(profile.timeoutOptionsSec()).containsExactly(30, 60);
        assertThat(profile.defaultMemoryMb()).isEqualTo(512);
        assertThat(profile.maxMemoryMb()).isEqualTo(1024);
        assertThat(profile.memoryOptionsMb()).containsExactly(512, 1024);
        assertThat(profile.toolVersion()).isEqualTo("10.0.401/MSTest4.0.2");
    }

    @Test
    void seedsDotnetCardTypesThatTheDomainAccepts() {
        final GradingProfile profile = catalog.find(PROFILE_ID).orElseThrow();

        assertThat(profile.runnerKind()).isEqualTo(RunnerKind.DOTNET);
        assertThat(profile.cardTypes()).containsExactly(
                new CardType("class", "Whole class", List.of(
                        new CardSelector("classes", "Type", CardSelector.DOTNET_TYPE_NAME, 1, 1))),
                new CardType("methods", "Specific methods", List.of(
                        new CardSelector("classes", "Type", CardSelector.DOTNET_TYPE_NAME, 1, 1),
                        new CardSelector("methods", "Methods", CardSelector.DOTNET_METHOD_NAME, 1, 100))));
    }

    @Test
    void rerunningTheMigrationLeavesASingleUnchangedRow() throws Exception {
        final String sql = StreamUtils.copyToString(
                new ClassPathResource(MIGRATION).getInputStream(), StandardCharsets.UTF_8);

        jdbcTemplate.execute(sql);
        jdbcTemplate.execute(sql);

        assertThat(jdbcTemplate.queryForObject(
                "SELECT count(*) FROM grading_profile WHERE id = ?", Integer.class, PROFILE_ID)).isEqualTo(1);
        assertThat(catalog.find(PROFILE_ID).orElseThrow().pids()).isEqualTo(128);
    }
}
