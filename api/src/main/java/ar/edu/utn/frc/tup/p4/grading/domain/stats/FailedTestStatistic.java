package ar.edu.utn.frc.tup.p4.grading.domain.stats;

import java.util.Objects;

/**
 * Value object representing an aggregated failure statistic for an individual test method.
 *
 * @param className fully-qualified test class name
 * @param methodName test method name
 * @param suite suite identifier
 * @param failureCount count of non-passing runs across real submissions
 */
public record FailedTestStatistic(
        String className,
        String methodName,
        String suite,
        long failureCount
) {

    /**
     * Compact constructor validating non-null constraints and positive counts.
     */
    public FailedTestStatistic {
        Objects.requireNonNull(className, "className must not be null");
        Objects.requireNonNull(methodName, "methodName must not be null");
        Objects.requireNonNull(suite, "suite must not be null");
        if (failureCount < 0) {
            throw new IllegalArgumentException("failureCount must not be negative");
        }
    }
}
