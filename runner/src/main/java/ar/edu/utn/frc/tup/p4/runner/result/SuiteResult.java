package ar.edu.utn.frc.tup.p4.runner.result;

import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * Execution state of one suite and the tests the runner discovered in it.
 *
 * <p>The discovered tests let the Sandbox know the total of a suite even when the suite never got to run
 * (for example, a timeout before any test finished).
 *
 * @param id         identifier of the suite, as declared in {@code suites.json}
 * @param status     how the execution of the suite ended
 * @param discovered every test method found in the suite, without duplicates
 * @param cpuStallMs CPU stall time in milliseconds from cgroup v2 cpu.pressure, null when not available
 * @param wallMs     elapsed wall clock time in milliseconds, null when not available
 */
@SuppressWarnings("PMD.CommentSize")
public record SuiteResult(String id, SuiteStatus status, List<TestId> discovered, Long cpuStallMs, Long wallMs) {

    /**
     * Legacy constructor without timing or stall metrics.
     *
     * @param suiteId     identifier of the suite
     * @param suiteStatus how the execution ended
     * @param tests       discovered tests
     */
    public SuiteResult(String suiteId, SuiteStatus suiteStatus, List<TestId> tests) {
        this(suiteId, suiteStatus, tests, null, null);
    }

    /**
     * Validates the suite and keeps its own immutable copy of the discovered tests.
     */
    public SuiteResult {
        Objects.requireNonNull(id, "id");
        if (id.isBlank()) {
            throw new IllegalArgumentException("suite id must not be blank");
        }
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(discovered, "discovered");
        if (cpuStallMs != null && cpuStallMs < 0) {
            throw new IllegalArgumentException("cpuStallMs must not be negative");
        }
        if (wallMs != null && wallMs < 0) {
            throw new IllegalArgumentException("wallMs must not be negative");
        }
        discovered = List.copyOf(discovered);
        Set<TestId> seen = new HashSet<>();
        for (TestId test : discovered) {
            if (!seen.add(test)) {
                throw new IllegalArgumentException("suite '" + id + "' discovers " + test + " twice");
            }
        }
    }
}
