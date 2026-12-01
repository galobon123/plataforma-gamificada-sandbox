package ar.edu.utn.frc.tup.p4.runner.suite.samples;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SuppressWarnings("PMD.CommentSize")
public class FastSample {
    @Test
    @Tag("fast")
    void isFast() {
        assertTrue(true);
    }
}
