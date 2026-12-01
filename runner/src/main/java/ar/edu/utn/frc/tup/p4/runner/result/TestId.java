package ar.edu.utn.frc.tup.p4.runner.result;

import java.util.Objects;

/**
 * A test method, identified by its class and its method name.
 *
 * @param className  binary name of the test class, as the JVM names it ({@code fixture.Outer$Inner} for a nested
 *                   class)
 * @param methodName name of the test method
 */
@SuppressWarnings("PMD.CommentSize")
public record TestId(String className, String methodName) {

    /**
     * Validates that both parts are present.
     */
    public TestId {
        requireText(className, "className");
        requireText(methodName, "methodName");
    }

    private static void requireText(String value, String name) {
        Objects.requireNonNull(value, name);
        if (value.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
    }
}
