package ar.edu.utn.frc.tup.p4.grading.adapter.persistence;

import ar.edu.utn.frc.tup.p4.grading.GradingProfileFixtures;
import ar.edu.utn.frc.tup.p4.executions.domain.port.ProfileCatalog;
import ar.edu.utn.frc.tup.p4.grading.domain.port.GradingProfileWriter;
import ar.edu.utn.frc.tup.p4.grading.domain.profile.CardSelector;
import ar.edu.utn.frc.tup.p4.grading.domain.profile.CardType;
import ar.edu.utn.frc.tup.p4.grading.domain.profile.GradingProfile;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.math.BigDecimal;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Contract tests for {@link GradingProfileCatalogAdapter} as the
 * {@link ProfileCatalog} implementation (HU-8.2-T2).
 */
@SpringBootTest
@ActiveProfiles("test")
class GradingProfileCatalogAdapterProfileCatalogTest {

    private static final String INACTIVE_ID = "inactive-profile";

    private static final String EXTRA_ACTIVE_ID = "extra-active";

    private static final String IMAGE = "ghcr.io/test/runner@sha256:"
            + "dddddddddddddddddddddddddddddddddddddddddddddddddddddddddddddddd";

    @Autowired
    private ProfileCatalog profileCatalog;

    @Autowired
    private GradingProfileWriter writer;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @AfterEach
    void cleanUp() {
        jdbcTemplate.update("DELETE FROM grading_profile WHERE id IN (?, ?)", INACTIVE_ID, EXTRA_ACTIVE_ID);
        jdbcTemplate.update("UPDATE grading_profile SET active = TRUE WHERE id = 'java21-junit'");
    }

    @Test
    void supportsReturnsTrueForActiveProfile() {
        assertThat(profileCatalog.supports("java21-junit")).isTrue();
    }

    @Test
    void supportsReturnsFalseForInactiveProfile() {
        writer.save(profile(INACTIVE_ID, false));

        assertThat(profileCatalog.supports(INACTIVE_ID)).isFalse();
    }

    @Test
    void supportsReturnsFalseForNonExistentAndBlankOrNullProfileIds() {
        assertThat(profileCatalog.supports("python3-pytest")).isFalse();
        assertThat(profileCatalog.supports("java21-pmd")).isFalse();
        assertThat(profileCatalog.supports("java21-checkstyle")).isFalse();
        assertThat(profileCatalog.supports("")).isFalse();
        assertThat(profileCatalog.supports("   ")).isFalse();
        assertThat(profileCatalog.supports(null)).isFalse();
    }

    @Test
    void supportedProfilesReturnsOnlyActiveIdsAndIsUnmodifiable() {
        writer.save(profile(INACTIVE_ID, false));
        writer.save(profile(EXTRA_ACTIVE_ID, true));

        final Set<String> profiles = profileCatalog.supportedProfiles();

        assertThat(profiles).containsExactlyInAnyOrder("dotnet10-mstest", "java21-junit", "java21-spring",
                "node22-vitest", EXTRA_ACTIVE_ID);
        assertThatThrownBy(() -> profiles.add("python3-pytest"))
                .isInstanceOf(UnsupportedOperationException.class);
    }

    private static GradingProfile profile(final String id, final boolean active) {
        return GradingProfileFixtures.withoutMinimums(id, "Test profile", active, IMAGE, null, null,
                new BigDecimal("1.50"), 128, 30, 256, 60, 512,
                List.of(30, 60), List.of(256, 512),
                List.of(new CardType("class", "Class", List.of(
                        new CardSelector("classes", "Class", "java-binary-name", 1, 1)))), null);
    }
}
