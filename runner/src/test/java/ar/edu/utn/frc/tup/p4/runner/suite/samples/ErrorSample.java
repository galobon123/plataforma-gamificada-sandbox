package ar.edu.utn.frc.tup.p4.runner.suite.samples;

import org.junit.jupiter.api.Test;

@SuppressWarnings("PMD.CommentSize")
public class ErrorSample {
    @Test
    void throwsException() {
        throw new RuntimeException("Unexpected error");
    }
}
