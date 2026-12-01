package ar.edu.utn.frc.tup.p4.grading.domain.scoring;

import java.util.List;
import java.util.Objects;

/**
 * Normalized outcome of a test method execution.
 *
 * @param suite suite identifier
 * @param className class name containing test
 * @param methodName test method name
 * @param tags tags of the test
 * @param status outcome status of test
 */
@SuppressWarnings("PMD.UnusedAssignment")
public record NormalizedTest(
        String suite,
        String className,
        String methodName,
        List<String> tags,
        TestStatus status
) {

    /**
     * Compact constructor ensuring immutability and non-null values.
     */
    public NormalizedTest {
        Objects.requireNonNull(suite, "suite must not be null");
        Objects.requireNonNull(className, "className must not be null");
        Objects.requireNonNull(methodName, "methodName must not be null");
        tags = tags != null ? List.copyOf(tags) : List.of();
        Objects.requireNonNull(status, "status must not be null");
    }

    /**
     * Convenience constructor without tags.
     *
     * @param newSuite suite identifier
     * @param newClassName class name
     * @param newMethodName method name
     * @param newStatus test outcome status
     */
    public NormalizedTest(final String newSuite, final String newClassName,
                          final String newMethodName, final TestStatus newStatus) {
        this(newSuite, newClassName, newMethodName, List.of(), newStatus);
    }
}
