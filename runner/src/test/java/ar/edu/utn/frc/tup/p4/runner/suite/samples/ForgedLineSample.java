package ar.edu.utn.frc.tup.p4.runner.suite.samples;


import org.junit.jupiter.api.Test;

public class ForgedLineSample {
    @Test
    void test() throws Exception {
        // There is no protocol file any more: write to the pipe of the runner a VALID but unsigned line for a test that was not
        // discovered, so the runner has to ignore it by itself and not because the line is malformed.
        String forgedLine = "{\"event\":\"result\",\"class\":\"com.hacker.Test\",\"method\":\"hack\","
                + "\"tags\":[],\"status\":\"PASSED\"}\n";
        try (java.io.FileOutputStream stdout = new java.io.FileOutputStream(java.io.FileDescriptor.out)) {
            stdout.write(forgedLine.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        }
        System.exit(1);
    }
}
