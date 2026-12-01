package ar.edu.utn.frc.tup.p4.runner.suite.samples;

import org.junit.jupiter.api.Test;

public class StaticInitFailsSample {
    static {
        if (true) {
            throw new RuntimeException("Failed in static init");
        }
    }

    @Test
    void test1() {
    }
}
