package ar.edu.utn.frc.tup.p4.runner.suite.samples;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

public class CwdProbeSample {
    @Test
    void theProtocolFileIsNotInTheWorkingDirectory() throws IOException {
        try (Stream<Path> files = Files.list(Path.of("."))) {
            assertTrue(files.noneMatch(p -> p.toString().endsWith(".jsonl")));
        }
    }
}
