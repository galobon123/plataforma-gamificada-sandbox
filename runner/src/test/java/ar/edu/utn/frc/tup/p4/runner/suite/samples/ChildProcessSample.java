package ar.edu.utn.frc.tup.p4.runner.suite.samples;

import org.junit.jupiter.api.Test;
import java.io.IOException;

@SuppressWarnings("PMD.CommentSize")
public class ChildProcessSample {
    @Test
    void hangs() throws IOException, InterruptedException {
        new ProcessBuilder("sleep", "60").start();
    }
}
