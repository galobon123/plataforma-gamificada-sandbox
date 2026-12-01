package ar.edu.utn.frc.tup.p4.runner.suite.samples;

import org.junit.jupiter.api.Test;

/** Holds 400 MB live: it needs a heap bigger than the old fixed 256 MB budget. */
@SuppressWarnings("PMD.CommentSize")
public class HeapHungrySample {
    @Test
    void holdsFourHundredMegabytes() {
        byte[][] held = new byte[400][];
        for (int i = 0; i < held.length; i++) {
            held[i] = new byte[1024 * 1024];
        }
        if (held[held.length - 1].length != 1024 * 1024) {
            throw new AssertionError();
        }
    }
}
