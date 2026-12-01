package ar.edu.utn.frc.tup.p4.runner.suite.samples;

import static org.junit.jupiter.api.Assertions.assertNotEquals;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** A parameterized method where one of the two invocations fails. */
@SuppressWarnings("PMD.CommentSize")
public class FailingParameterizedSample {

    /**
     * Fails for the value 2.
     *
     * @param value the argument of the invocation
     */
    @ParameterizedTest
    @ValueSource(ints = {1, 2})
    void failsForTwo(int value) {
        assertNotEquals(2, value);
    }
}
