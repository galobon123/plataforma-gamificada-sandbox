package ar.edu.utn.frc.tup.p4.grading.domain.manifest;

import java.math.BigDecimal;
import java.util.Objects;

/**
 * The six runner limits of a manifest (HU-3.1-T3, spec §3). All are mandatory.
 *
 * @param cpus CPUs granted to the runner container, greater than 0
 * @param memoryMb memory of the runner container in MB, at least 1
 * @param pids process limit of the runner container, at least 1
 * @param timeoutSec total timeout of the run in seconds, at least 1
 * @param maxResultBytes largest result POST body, envelope included (D10b)
 * @param maxTarballBytes largest accepted tarball size in bytes, from 1 to {@link #MAX_TARBALL_BYTES} (issue #275)
 */
public record ManifestLimits(BigDecimal cpus, int memoryMb, int pids, int timeoutSec, int maxResultBytes,
                             long maxTarballBytes) {

    /** Tail of the validation messages, followed by the rejected value. */
    private static final String GOT = ", got ";

    /** Smallest {@code max_result_bytes} the contract allows. */
    public static final int MIN_RESULT_BYTES = 4096;

    /** Largest {@code max_result_bytes}: nginx {@code client_max_body_size 2m}. */
    public static final int MAX_RESULT_BYTES = 2_097_152;

    /**
     * Largest {@code max_tarball_bytes}: the agent extracts at most 50 MiB of student files
     * (its {@code SourceArchive.MAX_TOTAL_BYTES}, provisional), so a larger cap would accept
     * archives that the extraction always rejects.
     */
    public static final long MAX_TARBALL_BYTES = 50L * 1024 * 1024;

    /** Largest {@code cpus} the agent accepts (its {@code RunnerLimits}). */
    public static final BigDecimal MAX_CPUS = BigDecimal.valueOf(1024);

    /** Largest {@code pids} the agent accepts (its {@code RunnerLimits}). */
    public static final int MAX_PIDS = 1_048_576;

    /**
     * Validates every limit.
     */
    public ManifestLimits {
        requireCpus(cpus, "runner.limits.cpus");
        requireAtLeastOne(memoryMb, "runner.limits.memory_mb");
        requirePids(pids, "runner.limits.pids");
        requireAtLeastOne(timeoutSec, "runner.limits.timeout_sec");
        if (maxResultBytes < MIN_RESULT_BYTES || maxResultBytes > MAX_RESULT_BYTES) {
            throw new IllegalArgumentException("runner.limits.max_result_bytes must be within "
                    + MIN_RESULT_BYTES + ".." + MAX_RESULT_BYTES + GOT + maxResultBytes);
        }
        requireAtLeastOne(maxTarballBytes, "runner.limits.max_tarball_bytes");
        if (maxTarballBytes > MAX_TARBALL_BYTES) {
            throw new IllegalArgumentException("runner.limits.max_tarball_bytes must be at most "
                    + MAX_TARBALL_BYTES + GOT + maxTarballBytes);
        }
    }

    /**
     * Validates that an integer limit is at least 1.
     *
     * @param value the limit value
     * @param field the field name for the exception message
     */
    public static void requireAtLeastOne(final int value, final String field) {
        if (value <= 0) {
            throw new IllegalArgumentException(field + " must be at least 1, got " + value);
        }
    }

    /**
     * Validates that a long limit is at least 1.
     *
     * @param value the limit value
     * @param field the field name for the exception message
     */
    public static void requireAtLeastOne(final long value, final String field) {
        if (value <= 0) {
            throw new IllegalArgumentException(field + " must be at least 1, got " + value);
        }
    }

    static void requireCpus(final BigDecimal cpus, final String field) {
        Objects.requireNonNull(cpus, field);
        if (cpus.signum() <= 0) {
            throw new IllegalArgumentException(field + " must be greater than 0, got " + cpus);
        }
        if (cpus.compareTo(MAX_CPUS) > 0) {
            throw new IllegalArgumentException(field + " must be at most " + MAX_CPUS + GOT + cpus);
        }
    }

    static void requirePids(final int pids, final String field) {
        requireAtLeastOne(pids, field);
        if (pids > MAX_PIDS) {
            throw new IllegalArgumentException(field + " must be at most " + MAX_PIDS + GOT + pids);
        }
    }
}
