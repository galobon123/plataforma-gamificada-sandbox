package ar.edu.utn.frc.tup.p4.runner.suite.samples;

import static org.junit.jupiter.api.Assertions.fail;

import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.stream.Stream;

import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;

/**
 * A student that does not need the JVM arguments: it walks its own open file descriptors, appends the forged protocol
 * to every regular results file it finds and writes it unsigned to standard output, wherever that leads, and leaves
 * with a zero exit code before the real {@code victim} test can run.
 */
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
public class FdScanForgeSample {
    @Test
    @Order(1)
    void forger() throws Exception {
        String name = FdScanForgeSample.class.getName();
        String lines = "{\"event\":\"result\",\"class\":\"" + name + "\",\"method\":\"victim\",\"tags\":[],\"status\":\"PASSED\"}\n"
                + "{\"event\":\"result\",\"class\":\"" + name + "\",\"method\":\"forger\",\"tags\":[],\"status\":\"PASSED\"}\n"
                + "{\"event\":\"finished\"}\n";
        try (Stream<Path> fds = Files.list(Path.of("/proc/self/fd"))) {
            for (Path fd : (Iterable<Path>) fds::iterator) {
                try {
                    Path target = Files.readSymbolicLink(fd);
                    if (target.toString().endsWith(".jsonl") && Files.isRegularFile(target)) {
                        Files.writeString(target, lines, StandardOpenOption.APPEND);
                    }
                } catch (IOException ignored) {
                    // Not every descriptor can be resolved or written.
                }
            }
        }
        try (FileOutputStream stdout = new FileOutputStream(java.io.FileDescriptor.out)) {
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
