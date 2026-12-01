package ar.edu.utn.frc.tup.p4.runner.suite.samples;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

public class ParamMethodSelectSample {
    @ParameterizedTest
    @ValueSource(ints = {1, 2})
    void paramMethod(int x) {
    }
}
