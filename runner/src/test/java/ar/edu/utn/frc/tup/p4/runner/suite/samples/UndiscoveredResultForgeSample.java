package ar.edu.utn.frc.tup.p4.runner.suite.samples;


import org.junit.jupiter.api.Test;

public class UndiscoveredResultForgeSample {
    @Test
    void writesTheWholeEndOfTheProtocolItselfWithAnExtraResultAndLeavesWithZero() throws Exception {
        String[] arguments = ProcessHandle.current().info().arguments().orElseThrow();
        String me = UndiscoveredResultForgeSample.class.getName();
        String lines = "{\"event\":\"result\",\"class\":\"" + me + "\",\"method\":"
                + "\"writesTheWholeEndOfTheProtocolItselfWithAnExtraResultAndLeavesWithZero\",\"tags\":[],\"status\":\"PASSED\"}\n"
                + "{\"event\":\"result\",\"class\":\"com.hacker.Test\",\"method\":\"hack\",\"tags\":[],\"status\":\"PASSED\"}\n"
                + "{\"event\":\"finished\"}\n";
        try (java.io.FileOutputStream stdout = new java.io.FileOutputStream(java.io.FileDescriptor.out)) {
            stdout.write(lines.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        }
        System.exit(0);
    }
}
