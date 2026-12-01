package ar.edu.utn.frc.tup.p4.runner.limits;

import java.util.Optional;

/**
 * The limits that the runner was told to expect from the container.
 * Each value present means "this limit must be in force".
 *
 * @param memoryBytes expected max memory in bytes
 * @param pids        expected max processes
 * @param cpus        expected max CPUs (quota / period)
 */
public record ExpectedLimits(Optional<Long> memoryBytes, Optional<Long> pids, Optional<Double> cpus) {
    /**
     * @return true if at least one limit is expected
     */
    public boolean hasAny() {
        return memoryBytes.isPresent() || pids.isPresent() || cpus.isPresent();
    }
}
