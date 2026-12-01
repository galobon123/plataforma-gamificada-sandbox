package ar.edu.utn.frc.tup.p4.grading.domain.scoring;

import java.util.Objects;

/**
 * A selected test resolved to its effective execution status when scoring.
 *
 * <p>The status is {@link TestStatus#NOT_RUN} when the test was selected by a suite but does not
 * appear in the normalized result, or when it could not be evaluated at all (the submission did not
 * compile or the suite failed). Otherwise it is the reported status of the test.
 *
 * @param className class name containing the test
 * @param methodName test method name
 * @param status effective status of the test
 */
public record EvaluatedTest(String className, String methodName, TestStatus status) {

    /**
     * Compact constructor validating non-null components.
     */
    public EvaluatedTest {
        Objects.requireNonNull(className, "className must not be null");
        Objects.requireNonNull(methodName, "methodName must not be null");
        Objects.requireNonNull(status, "status must not be null");
    }
}
