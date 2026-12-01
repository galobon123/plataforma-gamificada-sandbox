package ar.edu.utn.frc.tup.p4.agent.run;

/**
 * Resource limits of a runner container; the bounds are the runner's own.
 * @param cpus       CPUs, a positive decimal
 * @param memoryMb   memory in MiB; swap is the same value
 * @param pids       most processes
 * @param timeoutSec time for all the suites, in seconds
 */
public record RunnerLimits(double cpus, long memoryMb, long pids, int timeoutSec) {

    /** Largest CPU count the runner accepts. */
    private static final double MAX_CPUS = 1024.0;
    /** Largest memory the runner accepts, in MiB. */
    private static final long MAX_MEMORY_MB = 65_536L;
    /** Largest process count the runner accepts. */
    private static final long MAX_PIDS = 1_048_576L;
    /** Largest total timeout the runner accepts, in seconds. */
    private static final int MAX_TIMEOUT_SEC = 86_400;

    /** Rejects any value the runner would refuse. */
    public RunnerLimits {
        if (!(cpus > 0 && cpus <= MAX_CPUS)) {
            throw new IllegalArgumentException("cpus out of range");
        }
        if (memoryMb < 1 || memoryMb > MAX_MEMORY_MB) {
            throw new IllegalArgumentException("memoryMb out of range");
        }
        if (pids < 1 || pids > MAX_PIDS) {
            throw new IllegalArgumentException("pids out of range");
        }
        if (timeoutSec < 1 || timeoutSec > MAX_TIMEOUT_SEC) {
            throw new IllegalArgumentException("timeoutSec out of range");
        }
    }
}
