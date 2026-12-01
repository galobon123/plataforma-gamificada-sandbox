package ar.edu.utn.frc.tup.p4.agent.result;

import com.fasterxml.jackson.annotation.JsonUnwrapped;
import java.util.List;
import java.util.Objects;

/**
 * One test method: no message and no trace, by design (D8).
 *
 * @param suite  suite that ran it
 * @param test   class and method, flat on the wire
 * @param tags   sorted tags, may be empty
 * @param status aggregate of its invocations
 */
public record NormalizedTest(String suite, @JsonUnwrapped TestRef test, List<String> tags, TestStatus status) {

    /** Keeps an immutable copy of the tags. */
    public NormalizedTest {
        Objects.requireNonNull(suite, "suite");
        Objects.requireNonNull(test, "test");
        Objects.requireNonNull(status, "status");
        tags = List.copyOf(tags);
    }
}
