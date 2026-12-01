package ar.edu.utn.frc.tup.p4.agent.result;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;
import java.util.Objects;

/**
 * One suite of the normalized result, with the tests it discovered (D7).
 *
 * @param id          suite id from {@code grading.yml}
 * @param status      how the suite ended
 * @param discovered  every test method found in the suite
 * @param componentId component the suite evaluates; only in a schema-version 2 result, left out otherwise
 */
public record NormalizedSuite(String id, SuiteState status, List<TestRef> discovered,
                              @JsonInclude(JsonInclude.Include.NON_NULL) String componentId) {

    /** Keeps an immutable copy of the discovered tests. */
    public NormalizedSuite {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(status, "status");
        discovered = List.copyOf(discovered);
    }

    /**
     * A suite of a schema-version 1 result: no component.
     *
     * @param suiteId suite id from {@code grading.yml}
     * @param state   how the suite ended
     * @param found   every test method found in the suite
     */
    public NormalizedSuite(String suiteId, SuiteState state, List<TestRef> found) {
        this(suiteId, state, found, null);
    }
}
