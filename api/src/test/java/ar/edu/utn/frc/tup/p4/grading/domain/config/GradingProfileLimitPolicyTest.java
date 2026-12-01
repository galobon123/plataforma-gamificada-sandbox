package ar.edu.utn.frc.tup.p4.grading.domain.config;

import ar.edu.utn.frc.tup.p4.grading.GradingProfileFixtures;
import ar.edu.utn.frc.tup.p4.grading.domain.profile.GradingProfile;
import ar.edu.utn.frc.tup.p4.grading.domain.profile.GradingProfileTestFixtures;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Unit tests for {@link GradingProfileLimitPolicy} backed by {@link ar.edu.utn.frc.tup.p4.grading.domain.port.GradingProfileCatalog}.
 */
@DisplayName("GradingProfileLimitPolicy")
class GradingProfileLimitPolicyTest {

    private GradingProfileFixtures.InMemoryGradingProfileCatalog catalog;
    private GradingProfileLimitPolicy policy;

    @BeforeEach
    void setUp() {
        catalog = GradingProfileFixtures.catalog();
        policy = new GradingProfileLimitPolicy(catalog);
    }

    @Test
    @DisplayName("active profile is supported and returns catalog limits")
    void activeProfileIsSupportedAndReturnsCatalogLimits() {
        assertThat(policy.isSupported("java21-junit")).isTrue();
        assertThat(policy.getMaxTimeoutSec("java21-junit")).isEqualTo(120);
        assertThat(policy.getMaxMemoryMb("java21-junit")).isEqualTo(1024);
        assertThat(policy.getSupportedProfiles()).containsExactly("java21-junit");
    }

    @Test
    @DisplayName("inactive profile is unsupported and throws with inactivo message")
    void inactiveProfileIsUnsupportedAndThrowsInactiveMessage() {
        final GradingProfile inactive = GradingProfileFixtures.withoutMinimums(
                "inactive-profile",
                "Inactive Profile",
                false,
                GradingProfileFixtures.TEST_IMAGE,
                null,
                null,
                new BigDecimal("1.00"),
                256,
                60,
                512,
                60,
                512,
                List.of(10, 30, 60),
                List.of(256, 512),
                GradingProfileTestFixtures.SEED.cardTypes(), null
        );
        catalog.register(inactive);

        assertThat(policy.isSupported("inactive-profile")).isFalse();
        assertThat(policy.getSupportedProfiles()).doesNotContain("inactive-profile");

        assertThatThrownBy(() -> policy.validateProfile("inactive-profile"))
                .isInstanceOf(InvalidGradingConfigurationException.class)
                .satisfies(ex -> {
                    final InvalidGradingConfigurationException e = (InvalidGradingConfigurationException) ex;
                    assertThat(e.getField()).isEqualTo("profile");
                    assertThat(e.getMessage())
                            .isEqualTo("unsupported profile: profile 'inactive-profile' is inactive in the catalog");
                });

        assertThatThrownBy(() -> policy.getMaxTimeoutSec("inactive-profile"))
                .isInstanceOf(InvalidGradingConfigurationException.class)
                .hasMessageContaining("is inactive in the catalog");

        assertThatThrownBy(() -> policy.getMaxMemoryMb("inactive-profile"))
                .isInstanceOf(InvalidGradingConfigurationException.class)
                .hasMessageContaining("is inactive in the catalog");
    }

    @Test
    @DisplayName("unknown profile throws with no reconocido message")
    void unknownProfileThrowsUnrecognizedMessage() {
        assertThat(policy.isSupported("unknown-profile")).isFalse();
        assertThat(policy.isSupported(null)).isFalse();
        assertThat(policy.isSupported("   ")).isFalse();

        assertThatThrownBy(() -> policy.validateProfile("unknown-profile"))
                .isInstanceOf(InvalidGradingConfigurationException.class)
                .satisfies(ex -> {
                    final InvalidGradingConfigurationException e = (InvalidGradingConfigurationException) ex;
                    assertThat(e.getField()).isEqualTo("profile");
                    assertThat(e.getMessage())
                            .isEqualTo("unsupported profile: profile 'unknown-profile' not recognized in the profile catalog");
                });

        assertThatThrownBy(() -> policy.validateProfile(null))
                .isInstanceOf(InvalidGradingConfigurationException.class)
                .satisfies(ex -> {
                    final InvalidGradingConfigurationException e = (InvalidGradingConfigurationException) ex;
                    assertThat(e.getField()).isEqualTo("profile");
                    assertThat(e.getMessage())
                            .isEqualTo("unsupported profile: profile empty not recognized in the profile catalog");
                });

        assertThatThrownBy(() -> policy.validateProfile("   "))
                .isInstanceOf(InvalidGradingConfigurationException.class)
                .satisfies(ex -> {
                    final InvalidGradingConfigurationException e = (InvalidGradingConfigurationException) ex;
                    assertThat(e.getField()).isEqualTo("profile");
                    assertThat(e.getMessage())
                            .isEqualTo("unsupported profile: profile empty not recognized in the profile catalog");
                });
    }

    @Test
    @DisplayName("a profile outside the catalog throws UnsupportedProfileException, a blank one does not")
    void onlyACatalogMissThrowsTheUnsupportedProfileSubclass() {
        assertThatThrownBy(() -> policy.resolveLimits("unknown-profile"))
                .isInstanceOf(UnsupportedProfileException.class)
                .isInstanceOf(InvalidGradingConfigurationException.class);
        assertThatThrownBy(() -> policy.resolveLimits("  "))
                .isInstanceOf(InvalidGradingConfigurationException.class)
                .isNotInstanceOf(UnsupportedProfileException.class);
    }

    @Test
    @DisplayName("an inactive profile throws UnsupportedProfileException")
    void anInactiveProfileThrowsTheUnsupportedProfileSubclass() {
        final GradingProfile active = GradingProfileTestFixtures.SEED;
        catalog.register(GradingProfileFixtures.withoutMinimums("off", "Off", false, GradingProfileFixtures.TEST_IMAGE, null, null,
                active.cpus(), active.pids(), active.defaultTimeoutSec(), active.defaultMemoryMb(),
                active.maxTimeoutSec(), active.maxMemoryMb(), active.timeoutOptionsSec(),
                active.memoryOptionsMb(), active.cardTypes(), null));

        assertThatThrownBy(() -> policy.resolveLimits("off"))
                .isInstanceOf(UnsupportedProfileException.class);
    }

    @Test
    @DisplayName("a change in the catalog is seen without restart")
    void catalogChangesAreReflectedWithoutRestart() {
        final GradingProfile dynamicProfile = GradingProfileFixtures.withoutMinimums(
                "custom-dynamic",
                "Custom Dynamic Profile",
                true,
                GradingProfileFixtures.TEST_IMAGE,
                null,
                null,
                new BigDecimal("1.50"),
                256,
                90,
                768,
                90,
                768,
                List.of(10, 30, 90),
                List.of(256, 512, 768),
                GradingProfileTestFixtures.SEED.cardTypes(), null
        );

        assertThat(policy.isSupported("custom-dynamic")).isFalse();

        catalog.register(dynamicProfile);

        assertThat(policy.isSupported("custom-dynamic")).isTrue();
        assertThat(policy.getMaxTimeoutSec("custom-dynamic")).isEqualTo(90);
        assertThat(policy.getMaxMemoryMb("custom-dynamic")).isEqualTo(768);
        assertThat(policy.getSupportedProfiles()).contains("custom-dynamic");

        final GradingProfile updatedLimits = GradingProfileFixtures.withoutMinimums(
                "custom-dynamic",
                "Custom Dynamic Profile",
                true,
                GradingProfileFixtures.TEST_IMAGE,
                null,
                null,
                new BigDecimal("1.50"),
                256,
                110,
                900,
                110,
                900,
                List.of(10, 30, 110),
                List.of(256, 512, 900),
                GradingProfileTestFixtures.SEED.cardTypes(), null
        );
        catalog.register(updatedLimits);

        assertThat(policy.getMaxTimeoutSec("custom-dynamic")).isEqualTo(110);
        assertThat(policy.getMaxMemoryMb("custom-dynamic")).isEqualTo(900);
    }
}
