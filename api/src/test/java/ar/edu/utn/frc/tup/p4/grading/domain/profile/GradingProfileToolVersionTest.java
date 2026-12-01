package ar.edu.utn.frc.tup.p4.grading.domain.profile;

import ar.edu.utn.frc.tup.p4.grading.GradingProfileFixtures;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * HU-12.3-T2: the catalog profile carries an optional tool version and the
 * frozen {@link ToolSnapshot} is a plain immutable value.
 */
class GradingProfileToolVersionTest {

    private static GradingProfile withToolVersion(final String toolVersion) {
        final GradingProfile seed = GradingProfileTestFixtures.SEED;
        return GradingProfileFixtures.withoutMinimums(seed.id(), seed.displayName(), seed.active(), seed.image(),
                seed.desktopToolchainImage(), seed.desktopAlignmentNote(), seed.cpus(), seed.pids(),
                seed.defaultTimeoutSec(), seed.defaultMemoryMb(), seed.maxTimeoutSec(), seed.maxMemoryMb(),
                seed.timeoutOptionsSec(), seed.memoryOptionsMb(), seed.cardTypes(), toolVersion);
    }

    @Test
    void keepsTheToolVersionWhenPresent() {
        assertThat(withToolVersion("1.2.2").toolVersion()).isEqualTo("1.2.2");
    }

    @Test
    void theToolVersionIsOptional() {
        assertThat(withToolVersion(null).toolVersion()).isNull();
    }

    @Test
    void rejectsABlankToolVersionWithItsPublicField() {
        assertThatThrownBy(() -> withToolVersion(" "))
                .isInstanceOf(ProfileInvariantException.class)
                .hasFieldOrPropertyWithValue("field", "tool_version");
    }

    @Test
    void rejectsAToolVersionLongerThanTheColumn() {
        assertThatThrownBy(() -> withToolVersion("1".repeat(GradingProfile.MAX_TOOL_VERSION_LENGTH + 1)))
                .isInstanceOf(ProfileInvariantException.class)
                .hasFieldOrPropertyWithValue("field", "tool_version");
    }

    @Test
    void theToolSnapshotIsAValueWithTheFrozenCatalogData() {
        final ToolSnapshot snapshot = new ToolSnapshot(GradingProfileTestFixtures.SEED.image(), "1.2.2",
                new BigDecimal("2.00"), 512, 120, 1024, 120, 1024);

        assertThat(snapshot).isEqualTo(new ToolSnapshot(GradingProfileTestFixtures.SEED.image(), "1.2.2",
                new BigDecimal("2.00"), 512, 120, 1024, 120, 1024));
        assertThat(snapshot.toolVersion()).isEqualTo("1.2.2");
        assertThat(snapshot.memoryMb()).isEqualTo(1024);
    }
}
