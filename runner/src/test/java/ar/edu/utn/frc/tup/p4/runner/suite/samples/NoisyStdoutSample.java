package ar.edu.utn.frc.tup.p4.runner.suite.samples;

import org.junit.jupiter.api.Test;

/** An honest suite that prints a lot to standard output and standard error: that must not break the protocol. */
public class NoisyStdoutSample {
    @Test
    void prints() {
        for (int i = 0; i < 5_000; i++) {
            System.out.println("{\"event\":\"finished\"} noise " + i);
            System.err.println("noise on stderr " + i);
        }
    }
}
