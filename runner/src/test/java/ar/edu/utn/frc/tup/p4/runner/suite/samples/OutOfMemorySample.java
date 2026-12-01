package ar.edu.utn.frc.tup.p4.runner.suite.samples;

import org.junit.jupiter.api.Test;
import java.util.List;
import java.util.ArrayList;

@SuppressWarnings("PMD.CommentSize")
public class OutOfMemorySample {
    @Test
    void eatsMemory() {
        List<byte[]> memory = new ArrayList<>();
        while (true) {
            memory.add(new byte[1024 * 1024]); // 1MB chunks
        }
    }
}
