package ar.edu.utn.frc.tup.p4.grading;

import ar.edu.utn.frc.tup.p4.grading.domain.config.GradingConfigParser;
import ar.edu.utn.frc.tup.p4.grading.domain.config.GradingProfileLimitPolicy;
import ar.edu.utn.frc.tup.p4.grading.domain.port.GradingProfileCatalog;
import ar.edu.utn.frc.tup.p4.grading.domain.profile.GradingProfile;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Unit tests for {@link GradingProfileFixtures}.
 */
@DisplayName("GradingProfileFixtures")
class GradingProfileFixturesTest {

    @Test
    @DisplayName("catalog provides java21-junit profile with test runner image and catalog limits")
    void catalogProvidesJava21Profile() {
        final GradingProfileCatalog catalog = GradingProfileFixtures.catalog();

        final Optional<GradingProfile> profile = catalog.find("java21-junit");
        assertThat(profile).isPresent();
        assertThat(profile.get().active()).isTrue();
        assertThat(profile.get().image()).isEqualTo(GradingProfileFixtures.TEST_IMAGE);
        assertThat(profile.get().defaultTimeoutSec()).isEqualTo(120);
        assertThat(profile.get().defaultMemoryMb()).isEqualTo(1024);
        assertThat(profile.get().maxTimeoutSec()).isEqualTo(120);
        assertThat(profile.get().maxMemoryMb()).isEqualTo(1024);
    }

    @Test
    @DisplayName("policy and parser helpers create valid instances")
    void helpersCreateInstances() {
        final GradingProfileLimitPolicy policy = GradingProfileFixtures.policy();
        assertThat(policy).isNotNull();

        final GradingConfigParser parser = GradingProfileFixtures.parser();
        assertThat(parser).isNotNull();
    }
}
