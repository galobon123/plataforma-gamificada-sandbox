package ar.edu.utn.frc.tup.p4.grading.domain.scoring;

import java.util.List;
import java.util.Objects;

/**
 * Normalized outcome of a test suite execution.
 *
 * @param id suite identifier
 * @param status execution state of the suite
 * @param discovered tests discovered for this suite
 */
@SuppressWarnings("PMD.UnusedAssignment")
public record NormalizedSuite(String id, SuiteState status, List<TestRef> discovered) {

    /**
     * Compact constructor ensuring immutability and non-null values.
     */
    public NormalizedSuite {
        Objects.requireNonNull(id, "id must not be null");
        Objects.requireNonNull(status, "status must not be null");
        discovered = discovered != null ? List.copyOf(discovered) : List.of();
    }
}
