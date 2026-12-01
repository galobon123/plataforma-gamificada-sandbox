package ar.edu.utn.frc.tup.p4.runner.suite.samples;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

@SuppressWarnings("PMD.CommentSize")
public class ParameterizedSample {
    @ParameterizedTest
    @ValueSource(ints = {1, 2, 3})
    void isParameterized(int value) {
    }
}
