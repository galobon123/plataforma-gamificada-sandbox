package ar.edu.utn.frc.tup.p4.runner.limits;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

class LimitVerifierTest {

    @Test
    void verifiesFiniteAndStricterOrEqualLimits(@TempDir Path root) throws IOException {
        Files.writeString(root.resolve("memory.max"), "256000000\n");
        Files.writeString(root.resolve("pids.max"), "64\n");
        Files.writeString(root.resolve("cpu.max"), "50000 100000\n"); // 0.5 CPUs

        CgroupLimits cgroup = new CgroupLimits(root);
        LimitVerifier verifier = new LimitVerifier();

        ExpectedLimits expected = new ExpectedLimits(
                Optional.of(256000000L),
                Optional.of(100L),
                Optional.of(0.5)
        );

        Map<String, LimitVerificationResult> results = verifier.verify(expected, cgroup);

        assertThat(results).containsEntry("memory", new LimitVerificationResult.Applied());
        assertThat(results).containsEntry("pids", new LimitVerificationResult.Applied());
        assertThat(results).containsEntry("cpus", new LimitVerificationResult.Applied());
    }

    @Test
    void reportsNotAppliedForLooserLimits(@TempDir Path root) throws IOException {
        Files.writeString(root.resolve("memory.max"), "512000000\n");
        Files.writeString(root.resolve("pids.max"), "128\n");
        Files.writeString(root.resolve("cpu.max"), "200000 100000\n"); // 2.0 CPUs

        CgroupLimits cgroup = new CgroupLimits(root);
        LimitVerifier verifier = new LimitVerifier();

        ExpectedLimits expected = new ExpectedLimits(
                Optional.of(256000000L),
                Optional.of(64L),
                Optional.of(1.0)
        );

        Map<String, LimitVerificationResult> results = verifier.verify(expected, cgroup);

        assertThat(results.get("memory")).isInstanceOf(LimitVerificationResult.NotApplied.class);
        assertThat(results.get("pids")).isInstanceOf(LimitVerificationResult.NotApplied.class);
        assertThat(results.get("cpus")).isInstanceOf(LimitVerificationResult.NotApplied.class);
    }

    @Test
    void reportsNotAppliedForMaxLimits(@TempDir Path root) throws IOException {
        Files.writeString(root.resolve("memory.max"), "max\n");
        Files.writeString(root.resolve("pids.max"), "max\n");
        Files.writeString(root.resolve("cpu.max"), "max 100000\n");

        CgroupLimits cgroup = new CgroupLimits(root);
        LimitVerifier verifier = new LimitVerifier();

        ExpectedLimits expected = new ExpectedLimits(
                Optional.of(256000000L),
                Optional.of(64L),
                Optional.of(1.0)
        );

        Map<String, LimitVerificationResult> results = verifier.verify(expected, cgroup);

        assertThat(results.get("memory")).isInstanceOf(LimitVerificationResult.NotApplied.class);
        assertThat(results.get("pids")).isInstanceOf(LimitVerificationResult.NotApplied.class);
        assertThat(results.get("cpus")).isInstanceOf(LimitVerificationResult.NotApplied.class);
    }

    @Test
    void reportsUnknownForMissingFiles(@TempDir Path root) {
        CgroupLimits cgroup = new CgroupLimits(root);
        LimitVerifier verifier = new LimitVerifier();

        ExpectedLimits expected = new ExpectedLimits(
                Optional.of(256000000L),
                Optional.of(64L),
                Optional.of(1.0)
        );

        Map<String, LimitVerificationResult> results = verifier.verify(expected, cgroup);

        assertThat(results.get("memory")).isInstanceOf(LimitVerificationResult.Unknown.class);
        assertThat(results.get("pids")).isInstanceOf(LimitVerificationResult.Unknown.class);
        assertThat(results.get("cpus")).isInstanceOf(LimitVerificationResult.Unknown.class);
    }

    @Test
    void cpuToleranceIsApplied(@TempDir Path root) throws IOException {
        Files.writeString(root.resolve("cpu.max"), "100050 100000\n"); // 1.0005 CPUs

        CgroupLimits cgroup = new CgroupLimits(root);
        LimitVerifier verifier = new LimitVerifier();

        ExpectedLimits expected = new ExpectedLimits(Optional.empty(), Optional.empty(), Optional.of(1.0));

        Map<String, LimitVerificationResult> results = verifier.verify(expected, cgroup);

        // Within 0.001 tolerance, so 1.0005 is applied
        assertThat(results).containsEntry("cpus", new LimitVerificationResult.Applied());
    }
}
