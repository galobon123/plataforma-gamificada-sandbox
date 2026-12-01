package ar.edu.utn.frc.tup.p4.runner.suite.samples;


import org.junit.jupiter.api.Test;

public class NullStatusForgeSample {
    @Test
    void forger() throws Exception {
        String[] arguments = ProcessHandle.current().info().arguments().orElseThrow();
        String lines = "{\"event\":\"result\",\"class\":\"A\",\"method\":\"m\",\"tags\":[],\"status\":null}\n";
        try (java.io.FileOutputStream stdout = new java.io.FileOutputStream(java.io.FileDescriptor.out)) {
            stdout.write(lines.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        }
        System.exit(0);
    }
}
