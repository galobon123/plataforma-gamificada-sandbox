package ar.edu.utn.frc.tup.p4.runner.suite.samples;

import org.junit.jupiter.api.Test;

@SuppressWarnings("PMD.CommentSize")
public class InfiniteLoopSample {
    @Test
    void loops() {
        while (true) {
            try {
                Thread.sleep(100);
            } catch (InterruptedException e) {
                // Ignore
            }
        }
    }
}
