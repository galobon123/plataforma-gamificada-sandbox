package ar.edu.utn.frc.tup.p4.runner.suite.samples;

import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;

@SuppressWarnings("PMD.CommentSize")
public class DisabledSample {
    @Test
    @Disabled("Skipped for testing")
    void isSkipped() {
    }
}
