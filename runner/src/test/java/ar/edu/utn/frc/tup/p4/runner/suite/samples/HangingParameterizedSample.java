package ar.edu.utn.frc.tup.p4.runner.suite.samples;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

public class HangingParameterizedSample {
    @ParameterizedTest
    @ValueSource(ints = {1, 2, 3})
    void hangingParam(int val) {
        if (val == 2) {
            while (true) {
                // Pure infinite loop on 2nd invocation
            }
        }
    }
}
