package ar.edu.utn.frc.tup.p4.grading.adapter.controller.stats;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.Objects;

/**
 * Wire response representing an aggregated failed test entry in challenge statistics.
 *
 * @param className fully-qualified class name of the test
 * @param methodName method name of the test
 * @param suite suite identifier containing the test
 * @param failureCount count of times this test failed
 */
public record FailedTestResponse(
        @JsonProperty("class_name") String className,
        @JsonProperty("method_name") String methodName,
        @JsonProperty("suite") String suite,
        @JsonProperty("failure_count") long failureCount
) {

    /**
     * Compact constructor validating non-null members.
     */
    public FailedTestResponse {
        Objects.requireNonNull(className, "className must not be null");
        Objects.requireNonNull(methodName, "methodName must not be null");
        Objects.requireNonNull(suite, "suite must not be null");
    }
}
