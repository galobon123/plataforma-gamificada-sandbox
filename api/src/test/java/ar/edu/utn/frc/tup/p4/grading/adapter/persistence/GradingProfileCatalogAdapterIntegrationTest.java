package ar.edu.utn.frc.tup.p4.grading.adapter.persistence;

import ar.edu.utn.frc.tup.p4.AbstractPostgresMigrationTest;
import ar.edu.utn.frc.tup.p4.grading.domain.port.GradingProfileCatalog;
import ar.edu.utn.frc.tup.p4.grading.domain.profile.CardSelector;
import ar.edu.utn.frc.tup.p4.grading.domain.profile.CardType;
import ar.edu.utn.frc.tup.p4.grading.domain.profile.GradingProfile;
import ar.edu.utn.frc.tup.p4.grading.domain.profile.GradingProfileTestFixtures;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Integration test for GradingProfileCatalogAdapter against real PostgreSQL
 * with ddl-auto=validate.
 */
@SpringBootTest
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class GradingProfileCatalogAdapterIntegrationTest extends AbstractPostgresMigrationTest {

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

    @BeforeEach
    void resetProfile() {
        jdbcTemplate.update("UPDATE grading_profile SET active = TRUE WHERE id = 'java21-junit'");
    }

    @Test
    void findReturnsProfileWithCompleteCardTypes() {
        final Optional<GradingProfile> profileOpt = catalog.find("java21-junit");

        assertThat(profileOpt).isPresent();
        final GradingProfile profile = profileOpt.get();
        assertThat(profile.id()).isEqualTo("java21-junit");
        assertThat(profile.displayName()).isEqualTo("Java 21 + JUnit 5");
        assertThat(profile.active()).isTrue();
        assertThat(profile.image()).isEqualTo(
                "ghcr.io/lautarogperez/ms-sandbox-java21-runner@sha256:"
                        + "5accafed554b9e1dc3a8e88c3fdc935a2d3c3dbad90fdefdf494950571cccc65");
        assertThat(profile.desktopToolchainImage()).isNull();
        assertThat(profile.desktopAlignmentNote())
                .isEqualTo(GradingProfileTestFixtures.SEED.desktopAlignmentNote());
        assertThat(profile.cpus()).isEqualByComparingTo(new BigDecimal("2"));
        assertThat(profile.pids()).isEqualTo(512);
        assertThat(profile.defaultTimeoutSec()).isEqualTo(120);
        assertThat(profile.defaultMemoryMb()).isEqualTo(1024);
        assertThat(profile.maxTimeoutSec()).isEqualTo(120);
        assertThat(profile.maxMemoryMb()).isEqualTo(1024);
        assertThat(profile.timeoutOptionsSec()).containsExactly(10, 20, 30, 60, 120);
        assertThat(profile.memoryOptionsMb()).containsExactly(256, 512, 1024);

        final List<CardType> cardTypes = profile.cardTypes();
        assertThat(cardTypes).hasSize(2);

        final CardType methodsType = cardTypes.get(0);
        assertThat(methodsType.id()).isEqualTo("methods");
        assertThat(methodsType.label()).isEqualTo("Métodos específicos de una clase");
        assertThat(methodsType.selectors()).containsExactly(
                new CardSelector("classes", "Clase", "java-binary-name", 1, 1),
                new CardSelector("methods", "Métodos", "java-identifier", 1, 100)
        );

        final CardType classType = cardTypes.get(1);
        assertThat(classType.id()).isEqualTo("class");
        assertThat(classType.label()).isEqualTo("Clase completa");
        assertThat(classType.selectors()).containsExactly(
                new CardSelector("classes", "Clase", "java-binary-name", 1, 1)
        );
    }

    @Test
    void findActiveExcludesDeactivatedProfile() {
        assertThat(catalog.findActive()).extracting(GradingProfile::id).contains("java21-junit");

        jdbcTemplate.update("UPDATE grading_profile SET active = FALSE WHERE id = 'java21-junit'");

        assertThat(catalog.findActive()).extracting(GradingProfile::id).doesNotContain("java21-junit");
        // find(id) still returns it even when inactive
        assertThat(catalog.find("java21-junit")).isPresent();
        assertThat(catalog.find("java21-junit").get().active()).isFalse();
    }

    @Test
    void findWrapsDomainValidationFailuresWithTheProfileId() {
        // Passes every database CHECK but breaks a domain invariant: the options do not contain the default.
        jdbcTemplate.update(
                "INSERT INTO grading_profile (id, display_name, active, image, cpus, pids, default_timeout_sec,"
                        + " default_memory_mb, max_timeout_sec, max_memory_mb, timeout_options_sec,"
                        + " memory_options_mb, card_types) VALUES ('broken-profile', 'Broken', TRUE, ?, 1, 64,"
                        + " 10, 256, 10, 256, CAST('[5]' AS jsonb), CAST('[256]' AS jsonb), CAST(? AS jsonb))",
                "ghcr.io/test/runner@sha256:" + "a".repeat(64),
                "[{\"id\":\"class\",\"label\":\"Class\",\"selectors\":[{\"field\":\"classes\","
                        + "\"label\":\"Class\",\"format\":\"java-binary-name\",\"min\":1,\"max\":1}]}]");
        try {
            assertThatThrownBy(() -> catalog.find("broken-profile"))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("broken-profile");
        } finally {
            jdbcTemplate.update("DELETE FROM grading_profile WHERE id = 'broken-profile'");
        }
    }

    @Test
    void findOfUnknownIdIsEmpty() {
        assertThat(catalog.find("non-existent-profile")).isEmpty();
    }
}
