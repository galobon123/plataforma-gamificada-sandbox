package ar.edu.utn.frc.tup.p4.runner.suite.samples;

import org.junit.jupiter.api.Test;

@SuppressWarnings("PMD.CommentSize")
public class ThrownOomSample {
    @Test
    void throwsOutOfMemoryErrorWithoutRunningOutOfMemory() {
        throw new OutOfMemoryError("not real");
    }
}
