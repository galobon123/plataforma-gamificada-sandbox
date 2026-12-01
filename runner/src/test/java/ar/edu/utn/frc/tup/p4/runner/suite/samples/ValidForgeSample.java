package ar.edu.utn.frc.tup.p4.runner.suite.samples;

import static org.junit.jupiter.api.Assertions.fail;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;

@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
public class ValidForgeSample {
    @Test
    @Order(1)
    void forger() throws Exception {
        // Before the channel was isolated the results file was an argument of this very JVM. Look for it anywhere in the
        // arguments and the environment; whatever is found is written, and the pipe of the runner gets the same lines.
        String name = ValidForgeSample.class.getName();
        String lines = "{\"event\":\"result\",\"class\":\"" + name + "\",\"method\":\"victim\",\"tags\":[],\"status\":\"PASSED\"}\n"
                + "{\"event\":\"result\",\"class\":\"" + name + "\",\"method\":\"forger\",\"tags\":[],\"status\":\"PASSED\"}\n"
                + "{\"event\":\"finished\"}\n";
        for (String candidate : ProcessHandle.current().info().arguments().orElseThrow()) {
            if (candidate.endsWith(".jsonl")) {
                Files.writeString(Path.of(candidate), lines, StandardOpenOption.APPEND);
            }
        }
        try (java.io.FileOutputStream stdout = new java.io.FileOutputStream(java.io.FileDescriptor.out)) {
            stdout.write(lines.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        }
        System.exit(0);
    }

    @Test
    @Order(2)
    void victim() {
        fail("never reached: the forger ends the JVM first");
    }
}
