package ar.edu.utn.frc.tup.p4.grading.adapter.persistence;

import ar.edu.utn.frc.tup.p4.grading.domain.port.GradingProfileCatalog;
import ar.edu.utn.frc.tup.p4.grading.domain.profile.GradingProfile;
import ar.edu.utn.frc.tup.p4.grading.domain.profile.GradingProfileTestFixtures;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Consistency test verifying that the H2 seed loaded via data.sql
 * equals the canonical SEED constant.
 */
@SpringBootTest
@ActiveProfiles("test")
class GradingProfileSeedConsistencyTest {

    @Autowired
    private GradingProfileCatalog catalog;

    @Test
    @DisplayName("H2 data.sql seed matches canonical SEED constant")
    void h2SeedMatchesCanonicalConstant() {
        final Optional<GradingProfile> profile = catalog.find(GradingProfileTestFixtures.SEED.id());

        assertThat(profile).isPresent().contains(GradingProfileTestFixtures.SEED);
    }
}
