package ar.edu.utn.frc.tup.p4.runner.suite.samples;

import java.io.IOException;

import org.junit.jupiter.api.Test;

public class StdinReaderSample {
    @Test
    void test() throws IOException {
        // Will block if stdin is left open and empty
        int b = System.in.read();
        if (b != -1) {
            throw new RuntimeException("Expected EOF on stdin");
        }
    }
}
