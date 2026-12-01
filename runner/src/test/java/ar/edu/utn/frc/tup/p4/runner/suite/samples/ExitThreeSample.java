package ar.edu.utn.frc.tup.p4.runner.suite.samples;

import org.junit.jupiter.api.Test;

@SuppressWarnings({"PMD.CommentSize", "PMD.DoNotTerminateVM"})
public class ExitThreeSample {
    @Test
    void exitsWithTheCodeOfOutOfMemory() {
        // Same exit code (3) as an OutOfMemoryError in the child JVM, without running out of memory.
        System.exit(3);
    }
}
