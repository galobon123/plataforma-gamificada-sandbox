package ar.edu.utn.frc.tup.p4.runner.limits;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Verifies that expected limits are applied.
 */
@SuppressWarnings("PMD.CommentSize")
public class LimitVerifier {

    /** Tolerance for CPU limit comparison. */
    private static final double CPU_TOLERANCE = 0.001;

    /** Result key for memory limit verification. */
    private static final String LIMIT_MEMORY = "memory";

    /** Result key for PIDs limit verification. */
    private static final String LIMIT_PIDS = "pids";

    /** Result key for CPU limit verification. */
    private static final String LIMIT_CPUS = "cpus";

    /**
     * Constructs a new limit verifier.
     */
    @SuppressWarnings("PMD.UnnecessaryConstructor")
    public LimitVerifier() {
        // Explicit constructor for PMD/Checkstyle compliance
    }

    /**
     * Verifies the expected limits against the actual cgroup limits.
     *
     * @param expected the expected limits
     * @param cgroup   the actual cgroup limits
     * @return a map with the result per expected limit name
     *         (e.g. "memory", "pids", "cpus")
     */
    public Map<String, LimitVerificationResult> verify(ExpectedLimits expected, CgroupLimits cgroup) {
        Map<String, LimitVerificationResult> results = new LinkedHashMap<>();

        verifyMemory(expected, cgroup, results);
        verifyPids(expected, cgroup, results);
        verifyCpus(expected, cgroup, results);

        return results;
    }

    private void verifyMemory(ExpectedLimits expected, CgroupLimits cgroup, Map<String, LimitVerificationResult> results) {
        expected.memoryBytes().ifPresent(expectedMemory -> {
            LimitValue<Long> actual = cgroup.readMemoryMax();
            if (actual instanceof LimitValue.Unknown<Long> u) {
                results.put(LIMIT_MEMORY, new LimitVerificationResult.Unknown(u.reason()));
            } else if (actual instanceof LimitValue.Unlimited<Long>) {
                results.put(LIMIT_MEMORY, new LimitVerificationResult.NotApplied(
                        "Memory limit is unlimited (max). Expected <= " + expectedMemory + " bytes."));
            } else if (actual instanceof LimitValue.Limited<Long> l) {
                if (l.value() > expectedMemory) {
                    results.put(LIMIT_MEMORY, new LimitVerificationResult.NotApplied(
                            "Memory limit " + l.value() + " is looser than expected " + expectedMemory + " bytes."));
                } else {
                    results.put(LIMIT_MEMORY, new LimitVerificationResult.Applied());
                }
            }
        });
    }

    private void verifyPids(ExpectedLimits expected, CgroupLimits cgroup, Map<String, LimitVerificationResult> results) {
        expected.pids().ifPresent(expectedPids -> {
            LimitValue<Long> actual = cgroup.readPidsMax();
            if (actual instanceof LimitValue.Unknown<Long> u) {
                results.put(LIMIT_PIDS, new LimitVerificationResult.Unknown(u.reason()));
            } else if (actual instanceof LimitValue.Unlimited<Long>) {
                results.put(LIMIT_PIDS, new LimitVerificationResult.NotApplied(
                        "PIDs limit is unlimited (max). Expected <= " + expectedPids + "."));
            } else if (actual instanceof LimitValue.Limited<Long> l) {
                if (l.value() > expectedPids) {
                    results.put(LIMIT_PIDS, new LimitVerificationResult.NotApplied(
                            "PIDs limit " + l.value() + " is looser than expected " + expectedPids + "."));
                } else {
                    results.put(LIMIT_PIDS, new LimitVerificationResult.Applied());
                }
            }
        });
    }

    private void verifyCpus(ExpectedLimits expected, CgroupLimits cgroup, Map<String, LimitVerificationResult> results) {
        expected.cpus().ifPresent(expectedCpus -> {
            LimitValue<Double> actual = cgroup.readCpuMax();
            if (actual instanceof LimitValue.Unknown<Double> u) {
                results.put(LIMIT_CPUS, new LimitVerificationResult.Unknown(u.reason()));
            } else if (actual instanceof LimitValue.Unlimited<Double>) {
                results.put(LIMIT_CPUS, new LimitVerificationResult.NotApplied(
                        "CPU limit is unlimited (max). Expected <= " + expectedCpus + " CPUs."));
            } else if (actual instanceof LimitValue.Limited<Double> l) {
                if (l.value() > expectedCpus + CPU_TOLERANCE) {
                    results.put(LIMIT_CPUS, new LimitVerificationResult.NotApplied(
                            "CPU limit " + l.value() + " is looser than expected " + expectedCpus + " CPUs."));
                } else {
                    results.put(LIMIT_CPUS, new LimitVerificationResult.Applied());
                }
            }
        });
    }
}
