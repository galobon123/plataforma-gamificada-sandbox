package ar.edu.utn.frc.tup.p4.runner.suite.samples;

import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** A parameterized method that is disabled as a whole: it is skipped before any invocation exists. */
@SuppressWarnings("PMD.CommentSize")
public class DisabledParameterizedSample {

    /**
     * Never runs.
     *
     * @param value the argument of the invocation
     */
    @Disabled("skipped as a whole")
    @ParameterizedTest
    @ValueSource(ints = {1, 2})
    void skippedAsAWhole(int value) {
    }
}
