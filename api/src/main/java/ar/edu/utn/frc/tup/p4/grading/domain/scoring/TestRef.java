package ar.edu.utn.frc.tup.p4.grading.domain.scoring;

import java.util.Objects;

/**
 * Reference identifying a discovered test method.
 *
 * @param className fully qualified or simple class name
 * @param methodName test method name
 */
public record TestRef(String className, String methodName) {

    /**
     * Compact constructor validating non-null components.
     */
    public TestRef {
        Objects.requireNonNull(className, "className must not be null");
        Objects.requireNonNull(methodName, "methodName must not be null");
    }
}
