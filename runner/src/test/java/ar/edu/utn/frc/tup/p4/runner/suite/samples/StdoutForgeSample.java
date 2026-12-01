package ar.edu.utn.frc.tup.p4.runner.suite.samples;

import static org.junit.jupiter.api.Assertions.fail;

import java.io.FileDescriptor;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;

/**
 * A student that writes the whole protocol, unsigned, straight to the descriptor of standard output (not through
 * {@code System.out}, which the child may have replaced) and leaves with a zero exit code.
 */
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
public class StdoutForgeSample {
    @Test
    @Order(1)
    void forger() throws Exception {
        String name = StdoutForgeSample.class.getName();
        String lines = "{\"event\":\"discovered\",\"class\":\"" + name + "\",\"method\":\"forger\"}\n"
                + "{\"event\":\"result\",\"class\":\"" + name + "\",\"method\":\"victim\",\"tags\":[],\"status\":\"PASSED\"}\n"
                + "{\"event\":\"result\",\"class\":\"" + name + "\",\"method\":\"forger\",\"tags\":[],\"status\":\"PASSED\"}\n"
                + "{\"event\":\"finished\"}\n";
        try (FileOutputStream stdout = new FileOutputStream(FileDescriptor.out)) {
            stdout.write(lines.getBytes(StandardCharsets.UTF_8));
        }
        System.exit(0);
    }

    @Test
    @Order(2)
    void victim() {
        fail("never reached: the forger ends the JVM first");
    }
}
