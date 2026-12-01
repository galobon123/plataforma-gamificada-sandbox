package ar.edu.utn.frc.tup.p4.agent.result;

import java.util.Objects;

/**
 * A test method the runner discovered in a suite.
 *
 * @param className  binary name of the test class
 * @param methodName name of the test method
 */
public record TestRef(String className, String methodName) {

    /** Both names are required. */
    public TestRef {
        Objects.requireNonNull(className, "className");
        Objects.requireNonNull(methodName, "methodName");
    }
}
