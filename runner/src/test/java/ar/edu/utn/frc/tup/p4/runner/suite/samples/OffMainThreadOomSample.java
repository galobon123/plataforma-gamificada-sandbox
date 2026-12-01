package ar.edu.utn.frc.tup.p4.runner.suite.samples;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

public class OffMainThreadOomSample {
    @Test
    void runsOutOfMemoryInAnotherThread() throws Exception {
        Thread thread = new Thread(() -> {
            List<byte[]> hold = new ArrayList<>();
            while (true) {
                hold.add(new byte[8 * 1024 * 1024]);
            }
        });
        thread.start();
        thread.join();
    }
}
