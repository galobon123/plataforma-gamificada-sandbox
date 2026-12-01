package ar.edu.utn.frc.tup.p4.grading.domain.profile;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class ProfileAuditSnapshotTest {

    @Test
    void theSnapshotRecordsTheMinimumsOfTheProfile() {
        final GradingProfile seed = GradingProfileTestFixtures.SEED;
        final GradingProfile profile = new GradingProfile(
                seed.id(), seed.displayName(), seed.active(), seed.image(), null, null, new BigDecimal("2.00"),
                seed.pids(), 30, 320, 60, 1024, 60, 1024, List.of(30, 60), List.of(512, 1024), seed.cardTypes(),
                null);

        final ProfileAuditSnapshot snapshot = ProfileAuditSnapshot.from(profile);

        assertThat(snapshot.minTimeoutSec()).isEqualTo(30);
        assertThat(snapshot.minMemoryMb()).isEqualTo(320);
        assertThat(snapshot.defaultTimeoutSec()).isEqualTo(60);
        assertThat(snapshot.timeoutOptionsSec()).containsExactly(30, 60);
    }

    @Test
    void aNullProfileHasNoSnapshot() {
        assertThat(ProfileAuditSnapshot.from(null)).isNull();
    }
}
