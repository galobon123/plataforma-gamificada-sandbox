package ar.edu.utn.frc.tup.p4.runner.limits;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

class CgroupLimitsTest {

    @Test
    void readMemoryMaxLimited(@TempDir Path root) throws IOException {
        Files.writeString(root.resolve("memory.max"), "104857600\n");
        CgroupLimits limits = new CgroupLimits(root);
        assertThat(limits.readMemoryMax()).isEqualTo(new LimitValue.Limited<>(104857600L));
    }

    @Test
    void readMemoryMaxUnlimited(@TempDir Path root) throws IOException {
        Files.writeString(root.resolve("memory.max"), "max\n");
        CgroupLimits limits = new CgroupLimits(root);
        assertThat(limits.readMemoryMax()).isEqualTo(new LimitValue.Unlimited<>());
    }

    @Test
    void readMemoryMaxMissing(@TempDir Path root) {
        CgroupLimits limits = new CgroupLimits(root);
        assertThat(limits.readMemoryMax()).isInstanceOf(LimitValue.Unknown.class);
    }

    @Test
    void readPidsMaxLimited(@TempDir Path root) throws IOException {
        Files.writeString(root.resolve("pids.max"), "64\n");
        CgroupLimits limits = new CgroupLimits(root);
        assertThat(limits.readPidsMax()).isEqualTo(new LimitValue.Limited<>(64L));
    }

    @Test
    void readPidsMaxUnlimited(@TempDir Path root) throws IOException {
        Files.writeString(root.resolve("pids.max"), "max\n");
        CgroupLimits limits = new CgroupLimits(root);
        assertThat(limits.readPidsMax()).isEqualTo(new LimitValue.Unlimited<>());
    }

    @Test
    void readCpuMaxLimited(@TempDir Path root) throws IOException {
        Files.writeString(root.resolve("cpu.max"), "100000 100000\n");
        CgroupLimits limits = new CgroupLimits(root);
        assertThat(limits.readCpuMax()).isEqualTo(new LimitValue.Limited<>(1.0));
    }

    @Test
    void readCpuMaxFractional(@TempDir Path root) throws IOException {
        Files.writeString(root.resolve("cpu.max"), "50000 100000\n");
        CgroupLimits limits = new CgroupLimits(root);
        assertThat(limits.readCpuMax()).isEqualTo(new LimitValue.Limited<>(0.5));
    }

    @Test
    void readCpuMaxUnlimited(@TempDir Path root) throws IOException {
        Files.writeString(root.resolve("cpu.max"), "max 100000\n");
        CgroupLimits limits = new CgroupLimits(root);
        assertThat(limits.readCpuMax()).isEqualTo(new LimitValue.Unlimited<>());
    }

    @Test
    void readCpuMaxInvalidFormat(@TempDir Path root) throws IOException {
        Files.writeString(root.resolve("cpu.max"), "100000\n"); // Missing period
        CgroupLimits limits = new CgroupLimits(root);
        assertThat(limits.readCpuMax()).isInstanceOf(LimitValue.Unknown.class);
    }

    @Test
    void readCpuMaxZeroQuota(@TempDir Path root) throws IOException {
        Files.writeString(root.resolve("cpu.max"), "0 100000\n");
        CgroupLimits limits = new CgroupLimits(root);
        assertThat(limits.readCpuMax()).isInstanceOf(LimitValue.Unknown.class);
    }

    @Test
    void readCpuPressureTotalValid(@TempDir Path root) throws IOException {
        Files.writeString(root.resolve("cpu.pressure"), "some avg10=0.00 avg60=0.00 avg300=0.00 total=123456\n");
        CgroupLimits limits = new CgroupLimits(root);
        assertThat(limits.readCpuPressureTotal()).hasValue(123456L);
    }

    @Test
    void readCpuPressureTotalMissing(@TempDir Path root) {
        CgroupLimits limits = new CgroupLimits(root);
        assertThat(limits.readCpuPressureTotal()).isEmpty();
    }

    @Test
    void readCpuPressureTotalMalformed(@TempDir Path root) throws IOException {
        Files.writeString(root.resolve("cpu.pressure"), "some invalid format without total\n");
        CgroupLimits limits = new CgroupLimits(root);
        assertThat(limits.readCpuPressureTotal()).isEmpty();
    }
}
