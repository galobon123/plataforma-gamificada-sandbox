package ar.edu.utn.frc.tup.p4.testbuilder;

import ar.edu.utn.frc.tup.p4.grading.domain.manifest.ManifestLimits;

import java.math.BigDecimal;

/**
 * Fluent builder for creating {@link ManifestLimits} instances for manifest testing.
 */
public final class ManifestLimitsTestBuilder {

    /** Default CPU quota. */
    private static final BigDecimal DEFAULT_CPUS = new BigDecimal("2.0");

    /** Default memory limit in MB. */
    private static final int DEFAULT_MEMORY_MB = 1024;

    /** Default max process count. */
    private static final int DEFAULT_PIDS = 256;

    /** Default total timeout in seconds. */
    private static final int DEFAULT_TIMEOUT_SEC = 180;

    /** Default max result payload bytes (256 KiB). */
    private static final int DEFAULT_MAX_RESULT_BYTES = 262_144;

    /** Default max tarball bytes (10 MiB). */
    private static final long DEFAULT_MAX_TARBALL_BYTES = 10_485_760L;

    private BigDecimal cpus = DEFAULT_CPUS;
    private int memoryMb = DEFAULT_MEMORY_MB;
    private int pids = DEFAULT_PIDS;
    private int timeoutSec = DEFAULT_TIMEOUT_SEC;
    private int maxResultBytes = DEFAULT_MAX_RESULT_BYTES;
    private long maxTarballBytes = DEFAULT_MAX_TARBALL_BYTES;

    private ManifestLimitsTestBuilder() {
    }

    /**
     * Entrypoint for builder with valid limits.
     * @return a new builder
     */
    public static ManifestLimitsTestBuilder aManifestLimits() {
        return new ManifestLimitsTestBuilder();
    }

    /**
     * Overrides CPU quota.
     * @param cpusQuota CPU quota
     * @return this builder
     */
    public ManifestLimitsTestBuilder withCpus(final BigDecimal cpusQuota) {
        this.cpus = cpusQuota;
        return this;
    }

    /**
     * Overrides memory limit in MB.
     * @param mb memory limit
     * @return this builder
     */
    public ManifestLimitsTestBuilder withMemoryMb(final int mb) {
        this.memoryMb = mb;
        return this;
    }

    /**
     * Overrides max process count.
     * @param processLimit PID limit
     * @return this builder
     */
    public ManifestLimitsTestBuilder withPids(final int processLimit) {
        this.pids = processLimit;
        return this;
    }

    /**
     * Overrides timeout in seconds.
     * @param sec timeout seconds
     * @return this builder
     */
    public ManifestLimitsTestBuilder withTimeoutSec(final int sec) {
        this.timeoutSec = sec;
        return this;
    }

    /**
     * Overrides max result bytes cap.
     * @param bytes max result payload bytes
     * @return this builder
     */
    public ManifestLimitsTestBuilder withMaxResultBytes(final int bytes) {
        this.maxResultBytes = bytes;
        return this;
    }

    /**
     * Overrides max tarball bytes cap.
     * @param bytes max tarball bytes
     * @return this builder
     */
    public ManifestLimitsTestBuilder withMaxTarballBytes(final long bytes) {
        this.maxTarballBytes = bytes;
        return this;
    }

    /**
     * Builds the validated {@link ManifestLimits} instance.
     * @return configured limits instance
     */
    public ManifestLimits build() {
        return new ManifestLimits(cpus, memoryMb, pids, timeoutSec, maxResultBytes, maxTarballBytes);
    }
}
