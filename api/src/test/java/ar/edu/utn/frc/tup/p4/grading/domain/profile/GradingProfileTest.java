package ar.edu.utn.frc.tup.p4.grading.domain.profile;

import ar.edu.utn.frc.tup.p4.grading.GradingProfileFixtures;
import ar.edu.utn.frc.tup.p4.grading.domain.manifest.ManifestProfile;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;

import java.math.BigDecimal;
import java.util.Collections;
import java.util.List;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class GradingProfileTest {

    private static final String VALID_ID = "java21-junit";
    private static final String VALID_NAME = "Java 21 + JUnit 5";
    private static final String VALID_IMAGE =
            "ghcr.io/lautarogperez/ms-sandbox-java21-runner@sha256:"
                    + "5accafed554b9e1dc3a8e88c3fdc935a2d3c3dbad90fdefdf494950571cccc65";
    private static final BigDecimal VALID_CPUS = new BigDecimal("2");
    private static final int VALID_PIDS = 512;
    private static final int VALID_DEFAULT_TIMEOUT = 120;
    private static final int VALID_DEFAULT_MEMORY = 1024;
    private static final int VALID_MAX_TIMEOUT = 120;
    private static final int VALID_MAX_MEMORY = 1024;
    private static final List<Integer> VALID_TIMEOUT_OPTIONS = List.of(10, 20, 30, 60, 120);
    private static final List<Integer> VALID_MEMORY_OPTIONS = List.of(256, 512, 1024);

    private static List<CardType> validCardTypes() {
        return List.of(
                new CardType("methods", "Métodos específicos de una clase", List.of(
                        new CardSelector("classes", "Clase", "java-binary-name", 1, 1),
                        new CardSelector("methods", "Métodos", "java-identifier", 1, 100)
                )),
                new CardType("class", "Clase completa", List.of(
                        new CardSelector("classes", "Clase", "java-binary-name", 1, 1)
                ))
        );
    }

    private static GradingProfile validProfile() {
        return GradingProfileFixtures.withoutMinimums(
                VALID_ID,
                VALID_NAME,
                true,
                VALID_IMAGE,
                null,
                "Note pointing to decision 2",
                VALID_CPUS,
                VALID_PIDS,
                VALID_DEFAULT_TIMEOUT,
                VALID_DEFAULT_MEMORY,
                VALID_MAX_TIMEOUT,
                VALID_MAX_MEMORY,
                VALID_TIMEOUT_OPTIONS,
                VALID_MEMORY_OPTIONS,
                validCardTypes(), null
        );
    }

    @Test
    void validProfilePreservesFieldsAndConvertsToManifestProfile() {
        final GradingProfile profile = validProfile();

        assertThat(profile.id()).isEqualTo(VALID_ID);
        assertThat(profile.displayName()).isEqualTo(VALID_NAME);
        assertThat(profile.active()).isTrue();
        assertThat(profile.image()).isEqualTo(VALID_IMAGE);
        assertThat(profile.desktopToolchainImage()).isNull();
        assertThat(profile.desktopAlignmentNote()).isEqualTo("Note pointing to decision 2");
        assertThat(profile.cpus()).isEqualTo(VALID_CPUS);
        assertThat(profile.pids()).isEqualTo(VALID_PIDS);
        assertThat(profile.defaultTimeoutSec()).isEqualTo(VALID_DEFAULT_TIMEOUT);
        assertThat(profile.defaultMemoryMb()).isEqualTo(VALID_DEFAULT_MEMORY);
        assertThat(profile.maxTimeoutSec()).isEqualTo(VALID_MAX_TIMEOUT);
        assertThat(profile.maxMemoryMb()).isEqualTo(VALID_MAX_MEMORY);
        assertThat(profile.timeoutOptionsSec()).containsExactlyElementsOf(VALID_TIMEOUT_OPTIONS);
        assertThat(profile.memoryOptionsMb()).containsExactlyElementsOf(VALID_MEMORY_OPTIONS);
        assertThat(profile.cardTypes()).hasSize(2);

        final ManifestProfile manifest = profile.toManifestProfile();
        assertThat(manifest).isNotNull();
        assertThat(manifest.image()).isEqualTo(VALID_IMAGE);
        assertThat(manifest.cpus()).isEqualTo(VALID_CPUS);
        assertThat(manifest.pids()).isEqualTo(VALID_PIDS);
        assertThat(manifest.defaultTimeoutSec()).isEqualTo(VALID_DEFAULT_TIMEOUT);
        assertThat(manifest.defaultMemoryMb()).isEqualTo(VALID_DEFAULT_MEMORY);
    }

    @Test
    void rejectsImageWithoutDigest() {
        assertThatThrownBy(() -> GradingProfileFixtures.withoutMinimums(
                VALID_ID, VALID_NAME, true, "ghcr.io/org/runner:latest", null, null,
                VALID_CPUS, VALID_PIDS, VALID_DEFAULT_TIMEOUT, VALID_DEFAULT_MEMORY,
                VALID_MAX_TIMEOUT, VALID_MAX_MEMORY, VALID_TIMEOUT_OPTIONS, VALID_MEMORY_OPTIONS,
                validCardTypes(), null
        )).isInstanceOf(ProfileInvariantException.class).hasMessageContaining("image")
                .hasFieldOrPropertyWithValue("field", "image");
    }

    @Test
    void rejectsBlankDisplayNameWithItsPublicField() {
        assertThatThrownBy(() -> GradingProfileFixtures.withoutMinimums(
                VALID_ID, " ", true, VALID_IMAGE, null, null,
                VALID_CPUS, VALID_PIDS, VALID_DEFAULT_TIMEOUT, VALID_DEFAULT_MEMORY,
                VALID_MAX_TIMEOUT, VALID_MAX_MEMORY, VALID_TIMEOUT_OPTIONS, VALID_MEMORY_OPTIONS,
                validCardTypes(), null
        )).isInstanceOf(ProfileInvariantException.class)
                .hasFieldOrPropertyWithValue("field", "display_name");
    }

    @Test
    void rejectsEmptyCardTypesWithTheirPublicField() {
        assertThatThrownBy(() -> GradingProfileFixtures.withoutMinimums(
                VALID_ID, VALID_NAME, true, VALID_IMAGE, null, null,
                VALID_CPUS, VALID_PIDS, VALID_DEFAULT_TIMEOUT, VALID_DEFAULT_MEMORY,
                VALID_MAX_TIMEOUT, VALID_MAX_MEMORY, VALID_TIMEOUT_OPTIONS, VALID_MEMORY_OPTIONS,
                List.of(), null
        )).isInstanceOf(ProfileInvariantException.class)
                .hasFieldOrPropertyWithValue("field", "card_types");
    }

    @ParameterizedTest
    @NullAndEmptySource
    @MethodSource("invalidOptions")
    void rejectsInvalidResourceOptionsWithTheirPublicFields(final List<Integer> options) {
        assertThatThrownBy(() -> GradingProfileFixtures.withoutMinimums(
                VALID_ID, VALID_NAME, true, VALID_IMAGE, null, null,
                VALID_CPUS, VALID_PIDS, VALID_DEFAULT_TIMEOUT, VALID_DEFAULT_MEMORY,
                VALID_MAX_TIMEOUT, VALID_MAX_MEMORY, options, VALID_MEMORY_OPTIONS,
                validCardTypes(), null
        )).isInstanceOf(ProfileInvariantException.class)
                .hasFieldOrPropertyWithValue("field", "timeout_options_sec");

        assertThatThrownBy(() -> GradingProfileFixtures.withoutMinimums(
                VALID_ID, VALID_NAME, true, VALID_IMAGE, null, null,
                VALID_CPUS, VALID_PIDS, VALID_DEFAULT_TIMEOUT, VALID_DEFAULT_MEMORY,
                VALID_MAX_TIMEOUT, VALID_MAX_MEMORY, VALID_TIMEOUT_OPTIONS, options,
                validCardTypes(), null
        )).isInstanceOf(ProfileInvariantException.class)
                .hasFieldOrPropertyWithValue("field", "memory_options_mb");
    }

    private static Stream<List<Integer>> invalidOptions() {
        return Stream.of(Collections.singletonList(null), List.of(0), List.of(Integer.MAX_VALUE));
    }

    @Test
    void rejectsDesktopToolchainImageWithoutDigest() {
        assertThatThrownBy(() -> GradingProfileFixtures.withoutMinimums(
                VALID_ID, VALID_NAME, true, VALID_IMAGE, "ghcr.io/org/toolchain:tag", null,
                VALID_CPUS, VALID_PIDS, VALID_DEFAULT_TIMEOUT, VALID_DEFAULT_MEMORY,
                VALID_MAX_TIMEOUT, VALID_MAX_MEMORY, VALID_TIMEOUT_OPTIONS, VALID_MEMORY_OPTIONS,
                validCardTypes(), null
        )).isInstanceOf(ProfileInvariantException.class).hasMessageContaining("desktopToolchainImage")
                .hasFieldOrPropertyWithValue("field", "desktop_toolchain_image");
    }

    @Test
    void rejectsCpusOutOfRange() {
        assertThatThrownBy(() -> GradingProfileFixtures.withoutMinimums(
                VALID_ID, VALID_NAME, true, VALID_IMAGE, null, null,
                BigDecimal.ZERO, VALID_PIDS, VALID_DEFAULT_TIMEOUT, VALID_DEFAULT_MEMORY,
                VALID_MAX_TIMEOUT, VALID_MAX_MEMORY, VALID_TIMEOUT_OPTIONS, VALID_MEMORY_OPTIONS,
                validCardTypes(), null
        )).isInstanceOf(ProfileInvariantException.class).hasMessageContaining("cpus")
                .hasFieldOrPropertyWithValue("field", "cpus");

        assertThatThrownBy(() -> GradingProfileFixtures.withoutMinimums(
                VALID_ID, VALID_NAME, true, VALID_IMAGE, null, null,
                new BigDecimal("1024.01"), VALID_PIDS, VALID_DEFAULT_TIMEOUT, VALID_DEFAULT_MEMORY,
                VALID_MAX_TIMEOUT, VALID_MAX_MEMORY, VALID_TIMEOUT_OPTIONS, VALID_MEMORY_OPTIONS,
                validCardTypes(), null
        )).isInstanceOf(ProfileInvariantException.class).hasMessageContaining("cpus")
                .hasFieldOrPropertyWithValue("field", "cpus");
    }

    @Test
    void rejectsPidsOutOfRange() {
        assertThatThrownBy(() -> GradingProfileFixtures.withoutMinimums(
                VALID_ID, VALID_NAME, true, VALID_IMAGE, null, null,
                VALID_CPUS, 0, VALID_DEFAULT_TIMEOUT, VALID_DEFAULT_MEMORY,
                VALID_MAX_TIMEOUT, VALID_MAX_MEMORY, VALID_TIMEOUT_OPTIONS, VALID_MEMORY_OPTIONS,
                validCardTypes(), null
        )).isInstanceOf(ProfileInvariantException.class).hasMessageContaining("pids")
                .hasFieldOrPropertyWithValue("field", "pids");

        assertThatThrownBy(() -> GradingProfileFixtures.withoutMinimums(
                VALID_ID, VALID_NAME, true, VALID_IMAGE, null, null,
                VALID_CPUS, 1_048_577, VALID_DEFAULT_TIMEOUT, VALID_DEFAULT_MEMORY,
                VALID_MAX_TIMEOUT, VALID_MAX_MEMORY, VALID_TIMEOUT_OPTIONS, VALID_MEMORY_OPTIONS,
                validCardTypes(), null
        )).isInstanceOf(ProfileInvariantException.class).hasMessageContaining("pids")
                .hasFieldOrPropertyWithValue("field", "pids");
    }

    @Test
    void acceptsAgentMaximumCpusAndPids() {
        final GradingProfile profile = GradingProfileFixtures.withoutMinimums(
                VALID_ID, VALID_NAME, true, VALID_IMAGE, null, null,
                new BigDecimal("1024"), 1_048_576, VALID_DEFAULT_TIMEOUT, VALID_DEFAULT_MEMORY,
                VALID_MAX_TIMEOUT, VALID_MAX_MEMORY, VALID_TIMEOUT_OPTIONS, VALID_MEMORY_OPTIONS,
                validCardTypes(), null
        );

        assertThat(profile.cpus()).isEqualByComparingTo("1024");
        assertThat(profile.pids()).isEqualTo(1_048_576);
    }

    @Test
    void rejectsNonPositiveDefaults() {
        assertThatThrownBy(() -> GradingProfileFixtures.withoutMinimums(
                VALID_ID, VALID_NAME, true, VALID_IMAGE, null, null,
                VALID_CPUS, VALID_PIDS, 0, VALID_DEFAULT_MEMORY,
                VALID_MAX_TIMEOUT, VALID_MAX_MEMORY, VALID_TIMEOUT_OPTIONS, VALID_MEMORY_OPTIONS,
                validCardTypes(), null
        )).isInstanceOf(ProfileInvariantException.class).hasMessageContaining("defaultTimeoutSec")
                .hasFieldOrPropertyWithValue("field", "default_timeout_sec");

        assertThatThrownBy(() -> GradingProfileFixtures.withoutMinimums(
                VALID_ID, VALID_NAME, true, VALID_IMAGE, null, null,
                VALID_CPUS, VALID_PIDS, VALID_DEFAULT_TIMEOUT, 0,
                VALID_MAX_TIMEOUT, VALID_MAX_MEMORY, VALID_TIMEOUT_OPTIONS, VALID_MEMORY_OPTIONS,
                validCardTypes(), null
        )).isInstanceOf(ProfileInvariantException.class).hasMessageContaining("defaultMemoryMb")
                .hasFieldOrPropertyWithValue("field", "default_memory_mb");
    }

    @Test
    void rejectsDefaultTimeoutGreaterThanMax() {
        assertThatThrownBy(() -> GradingProfileFixtures.withoutMinimums(
                VALID_ID, VALID_NAME, true, VALID_IMAGE, null, null,
                VALID_CPUS, VALID_PIDS, 121, VALID_DEFAULT_MEMORY,
                120, VALID_MAX_MEMORY, List.of(10, 20, 121), VALID_MEMORY_OPTIONS,
                validCardTypes(), null
        )).isInstanceOf(ProfileInvariantException.class).hasMessageContaining("defaultTimeoutSec")
                .hasFieldOrPropertyWithValue("field", "default_timeout_sec");
    }

    @Test
    void rejectsDefaultMemoryGreaterThanMax() {
        assertThatThrownBy(() -> GradingProfileFixtures.withoutMinimums(
                VALID_ID, VALID_NAME, true, VALID_IMAGE, null, null,
                VALID_CPUS, VALID_PIDS, VALID_DEFAULT_TIMEOUT, 1025,
                VALID_MAX_TIMEOUT, 1024, VALID_TIMEOUT_OPTIONS, List.of(256, 512, 1025),
                validCardTypes(), null
        )).isInstanceOf(ProfileInvariantException.class).hasMessageContaining("defaultMemoryMb")
                .hasFieldOrPropertyWithValue("field", "default_memory_mb");
    }

    @Test
    void rejectsMemoryBelowTheMinimumTheSuiteHeapNeeds() {
        // The suite JVM gets memory_mb - 160 MB; 256 MB is the floor that leaves a useful heap (see 03-aislamiento).
        assertThat(GradingProfile.MIN_MEMORY_MB).isEqualTo(256);
        assertThatThrownBy(() -> GradingProfileFixtures.withoutMinimums(
                VALID_ID, VALID_NAME, true, VALID_IMAGE, null, null,
                VALID_CPUS, VALID_PIDS, VALID_DEFAULT_TIMEOUT, 512,
                VALID_MAX_TIMEOUT, 1024, VALID_TIMEOUT_OPTIONS, List.of(128, 512, 1024),
                validCardTypes(), null
        )).isInstanceOf(ProfileInvariantException.class).hasMessageContaining("memoryOptionsMb")
                .hasFieldOrPropertyWithValue("field", "memory_options_mb");

        assertThatThrownBy(() -> GradingProfileFixtures.withoutMinimums(
                VALID_ID, VALID_NAME, true, VALID_IMAGE, null, null,
                VALID_CPUS, VALID_PIDS, VALID_DEFAULT_TIMEOUT, 255,
                VALID_MAX_TIMEOUT, 1024, VALID_TIMEOUT_OPTIONS, List.of(255, 512, 1024),
                validCardTypes(), null
        )).isInstanceOf(ProfileInvariantException.class).hasMessageContaining("defaultMemoryMb")
                .hasFieldOrPropertyWithValue("field", "default_memory_mb");

        assertThatThrownBy(() -> GradingProfileFixtures.withoutMinimums(
                VALID_ID, VALID_NAME, true, VALID_IMAGE, null, null,
                VALID_CPUS, VALID_PIDS, VALID_DEFAULT_TIMEOUT, 255,
                VALID_MAX_TIMEOUT, 255, VALID_TIMEOUT_OPTIONS, List.of(255),
                validCardTypes(), null
        )).isInstanceOf(ProfileInvariantException.class).hasMessageContaining("maxMemoryMb")
                .hasFieldOrPropertyWithValue("field", "max_memory_mb");
    }

    @Test
    void acceptsMemoryExactlyAtTheMinimum() {
        GradingProfile profile = GradingProfileFixtures.withoutMinimums(
                VALID_ID, VALID_NAME, true, VALID_IMAGE, null, null,
                VALID_CPUS, VALID_PIDS, VALID_DEFAULT_TIMEOUT, 256,
                VALID_MAX_TIMEOUT, 256, VALID_TIMEOUT_OPTIONS, List.of(256),
                validCardTypes(), null);

        assertThat(profile.memoryOptionsMb()).containsExactly(256);
    }

    @Test
    void rejectsTimeoutOptionsUnordered() {
        assertThatThrownBy(() -> GradingProfileFixtures.withoutMinimums(
                VALID_ID, VALID_NAME, true, VALID_IMAGE, null, null,
                VALID_CPUS, VALID_PIDS, VALID_DEFAULT_TIMEOUT, VALID_DEFAULT_MEMORY,
                VALID_MAX_TIMEOUT, VALID_MAX_MEMORY, List.of(10, 60, 30, 120), VALID_MEMORY_OPTIONS,
                validCardTypes(), null
        )).isInstanceOf(ProfileInvariantException.class).hasMessageContaining("timeoutOptionsSec")
                .hasFieldOrPropertyWithValue("field", "timeout_options_sec");
    }

    @Test
    void rejectsTimeoutOptionsMissingDefault() {
        assertThatThrownBy(() -> GradingProfileFixtures.withoutMinimums(
                VALID_ID, VALID_NAME, true, VALID_IMAGE, null, null,
                VALID_CPUS, VALID_PIDS, VALID_DEFAULT_TIMEOUT, VALID_DEFAULT_MEMORY,
                VALID_MAX_TIMEOUT, VALID_MAX_MEMORY, List.of(10, 20, 30, 60), VALID_MEMORY_OPTIONS,
                validCardTypes(), null
        )).isInstanceOf(ProfileInvariantException.class).hasMessageContaining("timeoutOptionsSec")
                .hasFieldOrPropertyWithValue("field", "timeout_options_sec");
    }

    @Test
    void rejectsMemoryOptionsUnordered() {
        assertThatThrownBy(() -> GradingProfileFixtures.withoutMinimums(
                VALID_ID, VALID_NAME, true, VALID_IMAGE, null, null,
                VALID_CPUS, VALID_PIDS, VALID_DEFAULT_TIMEOUT, VALID_DEFAULT_MEMORY,
                VALID_MAX_TIMEOUT, VALID_MAX_MEMORY, VALID_TIMEOUT_OPTIONS, List.of(512, 256, 1024),
                validCardTypes(), null
        )).isInstanceOf(ProfileInvariantException.class).hasMessageContaining("memoryOptionsMb")
                .hasFieldOrPropertyWithValue("field", "memory_options_mb");
    }

    @Test
    void rejectsMemoryOptionsMissingDefault() {
        assertThatThrownBy(() -> GradingProfileFixtures.withoutMinimums(
                VALID_ID, VALID_NAME, true, VALID_IMAGE, null, null,
                VALID_CPUS, VALID_PIDS, VALID_DEFAULT_TIMEOUT, VALID_DEFAULT_MEMORY,
                VALID_MAX_TIMEOUT, VALID_MAX_MEMORY, VALID_TIMEOUT_OPTIONS, List.of(256, 512),
                validCardTypes(), null
        )).isInstanceOf(ProfileInvariantException.class).hasMessageContaining("memoryOptionsMb")
                .hasFieldOrPropertyWithValue("field", "memory_options_mb");
    }

    @Test
    void rejectsCardTypeWithoutClassesSelector() {
        assertThatThrownBy(() -> new CardType(
                "custom",
                "Custom Type",
                List.of(new CardSelector("methods", "Métodos", "java-identifier", 1, 10))
        )).isInstanceOf(ProfileInvariantException.class).hasMessageContaining("classes")
                .hasFieldOrPropertyWithValue("field", "card_types");
    }

    @Test
    void rejectsUnknownFormat() {
        assertThatThrownBy(() -> new CardSelector(
                "classes",
                "Clase",
                "regex-pattern",
                1,
                1
        )).isInstanceOf(ProfileInvariantException.class).hasMessageContaining("format")
                .hasFieldOrPropertyWithValue("field", "card_types");
    }

    @Test
    void rejectsSelectorMaxAbove100() {
        assertThatThrownBy(() -> new CardSelector(
                "methods",
                "Métodos",
                "java-identifier",
                1,
                101
        )).isInstanceOf(ProfileInvariantException.class).hasMessageContaining("max")
                .hasFieldOrPropertyWithValue("field", "card_types");
    }

    @Test
    void rejectsInvalidId() {
        assertThatThrownBy(() -> GradingProfileFixtures.withoutMinimums(
                "Java21_Junit", VALID_NAME, true, VALID_IMAGE, null, null,
                VALID_CPUS, VALID_PIDS, VALID_DEFAULT_TIMEOUT, VALID_DEFAULT_MEMORY,
                VALID_MAX_TIMEOUT, VALID_MAX_MEMORY, VALID_TIMEOUT_OPTIONS, VALID_MEMORY_OPTIONS,
                validCardTypes(), null
        )).isInstanceOf(ProfileInvariantException.class).hasMessageContaining("id")
                .hasFieldOrPropertyWithValue("field", "id");
    }

    @Test
    void rejectsMaxTimeoutAbove3600() {
        assertThatThrownBy(() -> GradingProfileFixtures.withoutMinimums(
                VALID_ID, VALID_NAME, true, VALID_IMAGE, null, null,
                VALID_CPUS, VALID_PIDS, VALID_DEFAULT_TIMEOUT, VALID_DEFAULT_MEMORY,
                3601, VALID_MAX_MEMORY, List.of(10, 20, 120), VALID_MEMORY_OPTIONS,
                validCardTypes(), null
        )).isInstanceOf(ProfileInvariantException.class).hasMessageContaining("maxTimeoutSec")
                .hasFieldOrPropertyWithValue("field", "max_timeout_sec");
    }

    @Test
    void rejectsMaxMemoryAbove65536() {
        assertThatThrownBy(() -> GradingProfileFixtures.withoutMinimums(
                VALID_ID, VALID_NAME, true, VALID_IMAGE, null, null,
                VALID_CPUS, VALID_PIDS, VALID_DEFAULT_TIMEOUT, VALID_DEFAULT_MEMORY,
                VALID_MAX_TIMEOUT, 65537, VALID_TIMEOUT_OPTIONS, VALID_MEMORY_OPTIONS,
                validCardTypes(), null
        )).isInstanceOf(ProfileInvariantException.class).hasMessageContaining("maxMemoryMb")
                .hasFieldOrPropertyWithValue("field", "max_memory_mb");
    }

    private static GradingProfile withMinimums(final int minTimeout, final int minMemory,
                                               final int defaultTimeout, final int defaultMemory,
                                               final List<Integer> timeoutOptions, final List<Integer> memoryOptions) {
        return new GradingProfile(
                VALID_ID, VALID_NAME, true, VALID_IMAGE, null, null,
                VALID_CPUS, VALID_PIDS, minTimeout, minMemory, defaultTimeout, defaultMemory,
                VALID_MAX_TIMEOUT, VALID_MAX_MEMORY, timeoutOptions, memoryOptions,
                validCardTypes(), null);
    }

    @Test
    void exposesTheMinimumsOfTheProfile() {
        final GradingProfile profile = withMinimums(30, 320, 60, 512, List.of(30, 60), List.of(320, 512));

        assertThat(profile.minTimeoutSec()).isEqualTo(30);
        assertThat(profile.minMemoryMb()).isEqualTo(320);
        assertThat(profile.timeoutOptionsSec()).containsExactly(30, 60);
        assertThat(profile.memoryOptionsMb()).containsExactly(320, 512);
    }

    @Test
    void aProfileBuiltWithoutMinimumsFallsBackToTheGlobalFloor() {
        final GradingProfile profile = validProfile();

        assertThat(profile.minTimeoutSec()).isEqualTo(GradingProfile.MIN_TIMEOUT_SEC);
        assertThat(profile.minMemoryMb()).isEqualTo(GradingProfile.MIN_MEMORY_MB);
    }

    @Test
    void acceptsMinimumsExactlyAtTheDefaults() {
        final GradingProfile profile = withMinimums(60, 512, 60, 512, List.of(60), List.of(512));

        assertThat(profile.minTimeoutSec()).isEqualTo(60);
        assertThat(profile.minMemoryMb()).isEqualTo(512);
    }

    @Test
    void rejectsMinimumMemoryBelowTheGlobalFloor() {
        assertThatThrownBy(() -> withMinimums(10, 255, 60, 512, List.of(10, 60), List.of(512)))
                .isInstanceOf(ProfileInvariantException.class)
                .hasMessageContaining("minMemoryMb")
                .hasFieldOrPropertyWithValue("field", "min_memory_mb");
    }

    @Test
    void rejectsMinimumTimeoutBelowTheGlobalFloor() {
        assertThatThrownBy(() -> withMinimums(0, 256, 60, 512, List.of(60), List.of(512)))
                .isInstanceOf(ProfileInvariantException.class)
                .hasMessageContaining("minTimeoutSec")
                .hasFieldOrPropertyWithValue("field", "min_timeout_sec");
    }

    @Test
    void rejectsMinimumMemoryAboveTheDefault() {
        assertThatThrownBy(() -> withMinimums(10, 513, 60, 512, List.of(10, 60), List.of(512)))
                .isInstanceOf(ProfileInvariantException.class)
                .hasMessageContaining("minMemoryMb")
                .hasFieldOrPropertyWithValue("field", "min_memory_mb");
    }

    @Test
    void rejectsMinimumTimeoutAboveTheDefault() {
        assertThatThrownBy(() -> withMinimums(61, 256, 60, 512, List.of(60), List.of(512)))
                .isInstanceOf(ProfileInvariantException.class)
                .hasMessageContaining("minTimeoutSec")
                .hasFieldOrPropertyWithValue("field", "min_timeout_sec");
    }

    @Test
    void rejectsATimeoutOptionBelowTheMinimum() {
        assertThatThrownBy(() -> withMinimums(30, 256, 60, 512, List.of(10, 30, 60), List.of(512)))
                .isInstanceOf(ProfileInvariantException.class)
                .hasMessageContaining("timeoutOptionsSec")
                .hasMessageContaining("30")
                .hasFieldOrPropertyWithValue("field", "timeout_options_sec");
    }

    @Test
    void rejectsAMemoryOptionBelowTheMinimum() {
        assertThatThrownBy(() -> withMinimums(10, 320, 60, 512, List.of(10, 60), List.of(256, 512)))
                .isInstanceOf(ProfileInvariantException.class)
                .hasMessageContaining("memoryOptionsMb")
                .hasMessageContaining("320")
                .hasFieldOrPropertyWithValue("field", "memory_options_mb");
    }
}
