package ar.edu.utn.frc.tup.p4.grading.adapter.persistence;

import ar.edu.utn.frc.tup.p4.AbstractPostgresMigrationTest;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Proves the typed JSONB mapping of {@link GradingProfileEntity} against the
 * real Flyway schema with ddl-auto=validate.
 */
@SpringBootTest
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@Transactional
class GradingProfileEntityJsonMappingIntegrationTest extends AbstractPostgresMigrationTest {

    @Autowired
    private GradingProfileRepository repository;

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

    @Test
    void readsSeededJsonbColumnsAsTypedLists() {
        final GradingProfileEntity entity = repository.findById("java21-junit").orElseThrow();

        assertThat(entity.getTimeoutOptionsSec()).containsExactly(10, 20, 30, 60, 120);
        assertThat(entity.getMemoryOptionsMb()).containsExactly(256, 512, 1024);
        assertThat(entity.getCardTypes()).hasSize(2);
        final GradingProfileEntity.CardTypeJson methods = entity.getCardTypes().get(0);
        assertThat(methods.id()).isEqualTo("methods");
        assertThat(methods.selectors()).hasSize(2);
        assertThat(methods.selectors().get(1))
                .isEqualTo(new GradingProfileEntity.CardSelectorJson(
                        "methods", "Métodos", "java-identifier", 1, 100));
    }

    @Test
    void writesTypedListsAsJsonbArraysWithNumericElements() {
        final GradingProfileEntity entity = new GradingProfileEntity(
                "typed-json", "Typed JSON", true,
                "ghcr.io/x/y@sha256:" + "a".repeat(64), null, null,
                new BigDecimal("1.50"), 128, 1, 256, 30, 256, 60, 512,
                List.of(30, 60), List.of(256, 512),
                List.of(new GradingProfileEntity.CardTypeJson("c", "Card", List.of(
                        new GradingProfileEntity.CardSelectorJson("classes", "Clase", "java-binary-name", 1, 1)))),
                null, null, Instant.parse("2026-10-19T10:00:00Z"));

        repository.saveAndFlush(entity);

        assertThat(jdbcTemplate.queryForObject(
                "SELECT jsonb_typeof(timeout_options_sec) || ',' || jsonb_typeof(timeout_options_sec -> 0)"
                        + " FROM grading_profile WHERE id = 'typed-json'", String.class))
                .isEqualTo("array,number");
        assertThat(jdbcTemplate.queryForObject(
                "SELECT card_types -> 0 -> 'selectors' -> 0 ->> 'format'"
                        + " FROM grading_profile WHERE id = 'typed-json'", String.class))
                .isEqualTo("java-binary-name");
    }

    @Test
    void roundTripsWrittenValuesThroughTheDatabase() {
        final GradingProfileEntity entity = new GradingProfileEntity(
                "typed-roundtrip", "Round trip", true,
                "ghcr.io/x/y@sha256:" + "b".repeat(64), null, null,
                new BigDecimal("1.00"), 128, 20, 256, 30, 256, 60, 512,
                List.of(30, 60), List.of(256, 512),
                List.of(new GradingProfileEntity.CardTypeJson("c", "Card", List.of(
                        new GradingProfileEntity.CardSelectorJson("classes", "Clase", "java-binary-name", 1, 1)))),
                null, null, Instant.parse("2026-10-19T10:00:00Z"));
        repository.saveAndFlush(entity);
        entityManager.clear();

        final GradingProfileEntity reloaded = repository.findById("typed-roundtrip").orElseThrow();

        assertThat(reloaded.getMinTimeoutSec()).isEqualTo(20);
        assertThat(reloaded.getMinMemoryMb()).isEqualTo(256);
        assertThat(reloaded.getTimeoutOptionsSec()).containsExactly(30, 60);
        assertThat(reloaded.getMemoryOptionsMb()).containsExactly(256, 512);
        assertThat(reloaded.getCardTypes()).isEqualTo(entity.getCardTypes());
    }
}
