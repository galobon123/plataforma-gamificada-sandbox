package ar.edu.utn.frc.tup.p4.agent.manifest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.p4.agent.run.RunnerLimits;
import java.util.OptionalLong;
import org.junit.jupiter.api.Test;

/** The bounds the manifest runner enforces on the tarball cap. */
class ManifestRunnerTest {

    private static final String IMAGE = "ghcr.io/org/runner@sha256:" + "ab".repeat(32);
    private static final RunnerLimits LIMITS = new RunnerLimits(1, 512, 100, 60);

    private static ManifestRunner runner(OptionalLong tarballBytes) {
        return new ManifestRunner(IMAGE, LIMITS, 1024, tarballBytes);
    }

    @Test
    void acceptsTheCapsFromOneByteUpToTheCeiling() {
        assertThat(runner(OptionalLong.of(ManifestRunner.MIN_TARBALL_BYTES)).maxTarballBytes()).isPresent();
        assertThat(runner(OptionalLong.of(ManifestRunner.MAX_TARBALL_BYTES)).maxTarballBytes()).isPresent();
        assertThat(runner(OptionalLong.empty()).maxTarballBytes()).isEmpty();
    }

    @Test
    void refusesACapAboveTheCeiling() {
        OptionalLong tooBig = OptionalLong.of(ManifestRunner.MAX_TARBALL_BYTES + 1);

        assertThatThrownBy(() -> runner(tooBig))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("maxTarballBytes must be at most");
    }

    @Test
    void refusesACapThatIsNotPositive() {
        assertThatThrownBy(() -> runner(OptionalLong.of(0)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("maxTarballBytes must be positive");
    }
}
