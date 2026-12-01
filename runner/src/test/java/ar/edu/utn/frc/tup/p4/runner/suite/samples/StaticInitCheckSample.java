package ar.edu.utn.frc.tup.p4.runner.suite.samples;

import org.junit.jupiter.api.Test;

public class StaticInitCheckSample {
    static {
        // The key of the run is read off stdin before any student class is loaded: by now stdin has to be at EOF, so
        // this code cannot read it.
        try {
            if (System.in.read() != -1) {
                System.exit(1);
            }
        } catch (Exception e) {
            System.exit(1);
        }
    }

    @Test
    void test() {
    }
}
