package ar.edu.utn.frc.tup.p4.runner.suite.samples;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

public class BeforeAllFailsSample {
    @BeforeAll
    static void beforeAll() {
        throw new RuntimeException("Failed in BeforeAll");
    }

    @Test
    void test1() {
    }

    @Test
    void test2() {
    }
}
