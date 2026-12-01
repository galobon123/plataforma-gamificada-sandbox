package ar.edu.utn.frc.tup.p4.runner;

import ar.edu.utn.frc.tup.p4.runner.process.ProcessGroup;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.apache.commons.compress.archivers.tar.TarArchiveEntry;
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;

@SuppressWarnings("PMD.CommentSize")
class RunnerMainTest {

    static final class TestTarBuilder {
        private final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        private final TarArchiveOutputStream out = new TarArchiveOutputStream(bytes);

        TestTarBuilder() {
            out.setLongFileMode(TarArchiveOutputStream.LONGFILE_POSIX);
        }

        TestTarBuilder file(String name, String content) {
            byte[] contentBytes = content.getBytes(StandardCharsets.UTF_8);
            TarArchiveEntry entry = new TarArchiveEntry(name, true);
            entry.setSize(contentBytes.length);
            try {
                out.putArchiveEntry(entry);
                out.write(contentBytes);
                out.closeArchiveEntry();
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
            return this;
        }

        byte[] build() {
            try {
                out.finish();
                out.close();
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
            return bytes.toByteArray();
        }
    }

    private String getClasspath() {
        String cp = System.getProperty("java.class.path");
        if (cp == null || cp.isEmpty()) {
            return System.getProperty("java.home");
        }
        return java.util.stream.Stream.concat(java.util.Arrays.stream(cp.split(java.io.File.pathSeparator)), launcherJars())
            .filter(s -> !s.isEmpty())
            .map(s -> Path.of(s).toAbsolutePath().toString())
            .collect(java.util.stream.Collectors.joining(java.io.File.pathSeparator));
    }

    /** The launcher is not on the classpath of the tests (see runner/pom.xml), but the suite child needs it. */
    private static java.util.stream.Stream<String> launcherJars() {
        String dir = System.getProperty("runner.test.launcher.dir");
        if (dir == null) {
            return java.util.stream.Stream.empty();
        }
        try (java.util.stream.Stream<Path> jars = Files.list(Path.of(dir))) {
            return jars.map(Path::toString).toList().stream();
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    private static Path write(Path dir, String relative, String content) throws IOException {
        Path target = dir.resolve(relative);
        Files.createDirectories(target.getParent());
        return Files.writeString(target, content);
    }

    private int run(Path studentDir, Path suitesFile, Path outputDir, Path outputBase, Path workDir, InputStream stdin, ByteArrayOutputStream stderr) {
        PrintStream err = new PrintStream(stderr);
        return RunnerMain.run(new String[]{
                "--student", studentDir.toString(),
                "--suites", suitesFile.toString(),
                "--output", outputDir.toString(),
                "--output-base", outputBase.toString(),
                "--work", workDir.toString(),
                "--libs", getClasspath()
        }, stdin, err);
    }

    private int runWithArgs(String[] args, InputStream stdin, ByteArrayOutputStream stderr) {
        return RunnerMain.run(args, stdin, new PrintStream(stderr));
    }

    // Fails falsely if: The runner doesn't write results.json at all but returns 0.
    @Test
    void everythingGreenRunsTestsAndWritesResults(@TempDir Path base) throws IOException {
        Assumptions.assumeTrue(ProcessGroup.isSupported());
        Path studentDir = base.resolve("student");
        write(studentDir, "src/main/java/pkg/Calculator.java", "package pkg; public class Calculator { public int add(int a, int b) { return a + b; } }");
        
        byte[] tar = new TestTarBuilder().file("src/test/java/pkg/CalculatorTest.java", 
            "package pkg; import org.junit.jupiter.api.Test; import static org.junit.jupiter.api.Assertions.assertEquals; " +
            "public class CalculatorTest { @Test void adds() { assertEquals(2, new Calculator().add(1, 1)); } }").build();

        Path suitesFile = base.resolve("suites.json");
        Files.writeString(suitesFile, "{\"schema\": \"sandbox.runner.suites/v1\", \"suites\": [" +
                "{\"id\": \"suite1\", \"classes\": [\"pkg.CalculatorTest\"], \"timeout_seconds\": 10}]}");

        Path outputBase = base.resolve("out"); Files.createDirectories(outputBase);
        Path outputDir = outputBase.resolve("results");
        Path workDir = base.resolve("work");

        ByteArrayOutputStream stderr = new ByteArrayOutputStream();
        int exitCode = run(studentDir, suitesFile, outputDir, outputBase, workDir, new ByteArrayInputStream(tar), stderr);

        assertThat(exitCode).isEqualTo(0);
        Path resultsFile = outputDir.resolve("results.json");
        assertThat(resultsFile).exists();
        String json = Files.readString(resultsFile);
        assertThat(json).contains("\"status\":\"OK\"");
        assertThat(json).contains("\"status\":\"PASSED\"");
    }

    // Fails falsely if: The runner crashes instead of recording the failure.
    @Test
    void failingTestWritesResultsWithFailure(@TempDir Path base) throws IOException {
        Assumptions.assumeTrue(ProcessGroup.isSupported());
        Path studentDir = base.resolve("student");
        write(studentDir, "src/main/java/pkg/Calculator.java", "package pkg; public class Calculator { public int add(int a, int b) { return 0; } }");
        
        byte[] tar = new TestTarBuilder().file("src/test/java/pkg/CalculatorTest.java", 
            "package pkg; import org.junit.jupiter.api.Test; import static org.junit.jupiter.api.Assertions.assertEquals; " +
            "public class CalculatorTest { @Test void adds() { assertEquals(2, new Calculator().add(1, 1)); } }").build();

        Path suitesFile = base.resolve("suites.json");
        Files.writeString(suitesFile, "{\"schema\": \"sandbox.runner.suites/v1\", \"suites\": [" +
                "{\"id\": \"suite1\", \"classes\": [\"pkg.CalculatorTest\"], \"timeout_seconds\": 10}]}");

        Path outputBase = base.resolve("out"); Files.createDirectories(outputBase);
        Path outputDir = outputBase.resolve("results");
        Path workDir = base.resolve("work");

        ByteArrayOutputStream stderr = new ByteArrayOutputStream();
        int exitCode = run(studentDir, suitesFile, outputDir, outputBase, workDir, new ByteArrayInputStream(tar), stderr);

        assertThat(exitCode).isEqualTo(0);
        String json = Files.readString(outputDir.resolve("results.json"));
        assertThat(json).contains("\"status\":\"FAILED\""); // The invocation failed
    }

    // Fails falsely if: A compiler error crashes the runner with exit 1.
    @Test
    void compilationErrorWritesFailedResultsAndExitsZero(@TempDir Path base) throws IOException {
        Path studentDir = base.resolve("student");
        write(studentDir, "src/main/java/pkg/Bad.java", "package pkg; public class Bad { syntax error }");
        
        byte[] tar = new TestTarBuilder().file("src/test/java/pkg/BadTest.java", 
            "package pkg; import org.junit.jupiter.api.Test; public class BadTest { @Test void t() {} }").build();

        Path suitesFile = base.resolve("suites.json");
        Files.writeString(suitesFile, "{\"schema\": \"sandbox.runner.suites/v1\", \"suites\": [" +
                "{\"id\": \"suite1\", \"classes\": [\"pkg.BadTest\"], \"timeout_seconds\": 10}]}");

        Path outputBase = base.resolve("out"); Files.createDirectories(outputBase);
        Path outputDir = outputBase.resolve("results");
        Path workDir = base.resolve("work");

        ByteArrayOutputStream stderr = new ByteArrayOutputStream();
        int exitCode = run(studentDir, suitesFile, outputDir, outputBase, workDir, new ByteArrayInputStream(tar), stderr);

        assertThat(exitCode).isEqualTo(0);
        String json = Files.readString(outputDir.resolve("results.json"));
        assertThat(json).contains("\"compilation\":{\"status\":\"FAILED\",\"reason\":\"rejected\"}");
        assertThat(json).contains("\"suites\":[]");
        assertThat(json).contains("\"invocations\":[]");
    }

    // Fails falsely if: a failed compilation leaves the professor evidence (stderr) empty, as in job 241 of the e2e.
    @Test
    void compilationErrorPrintsTheCompilerDiagnosticsToStderr(@TempDir Path base) throws IOException {
        Path studentDir = base.resolve("student");
        write(studentDir, "src/main/java/pkg/Calculator.java", "package pkg; public class Calculator { public int sum(int a, int b) { return a + b; } }");

        byte[] tar = new TestTarBuilder().file("src/test/java/pkg/HiddenTest.java",
            "package pkg; import org.junit.jupiter.api.Test; public class HiddenTest { /* ‮ */ @Test void \"Calculator sum\"() {} }").build();

        Path suitesFile = base.resolve("suites.json");
        Files.writeString(suitesFile, "{\"schema\": \"sandbox.runner.suites/v1\", \"suites\": [" +
                "{\"id\": \"suite1\", \"classes\": [\"pkg.HiddenTest\"], \"timeout_seconds\": 10}]}");

        Path outputBase = base.resolve("out"); Files.createDirectories(outputBase);
        Path outputDir = outputBase.resolve("results");

        ByteArrayOutputStream stderr = new ByteArrayOutputStream();
        int exitCode = run(studentDir, suitesFile, outputDir, outputBase, base.resolve("work"), new ByteArrayInputStream(tar), stderr);

        assertThat(exitCode).isEqualTo(0);
        String json = Files.readString(outputDir.resolve("results.json"));
        assertThat(json).contains("\"compilation\":{\"status\":\"FAILED\",\"reason\":\"rejected\"}");
        // The diagnostics quote the hidden test, so they stay out of the result the student sees.
        assertThat(json).doesNotContain("HiddenTest.java").doesNotContain("error:").doesNotContain("Calculator sum");
        String err = stderr.toString();
        assertThat(err).contains("Compilation failed (rejected)").contains("HiddenTest.java").contains("error:");
        // javac echoes the source line: a right-to-left override from it never reaches the evidence raw. javac writes
        // in the native encoding, so only a UTF-8 platform (the runner image) carries the character for us to escape.
        assertThat(err).doesNotContain("‮").doesNotContain("expected\r");
        if ("UTF-8".equalsIgnoreCase(System.getProperty("native.encoding"))) {
            assertThat(err).contains("\\u202e");
        }
        // The path of the runner workspace is not part of the evidence.
        assertThat(err).doesNotContain(base.resolve("work").toString());
    }

    // Fails falsely if: The student test is not overwritten by the hidden test.
    @Test
    void hiddenTestOverlaysStudentFile(@TempDir Path base) throws IOException {
        Assumptions.assumeTrue(ProcessGroup.isSupported());
        Path studentDir = base.resolve("student");
        // Student provides a fake test that passes
        write(studentDir, "src/test/java/pkg/SomeTest.java", "package pkg; import org.junit.jupiter.api.Test; public class SomeTest { @Test void t() { } }");
        
        // Hidden test overrides it and fails
        byte[] tar = new TestTarBuilder().file("src/test/java/pkg/SomeTest.java", 
            "package pkg; import org.junit.jupiter.api.Test; import static org.junit.jupiter.api.Assertions.fail; public class SomeTest { @Test void t() { fail(\"hidden\"); } }").build();

        Path suitesFile = base.resolve("suites.json");
        Files.writeString(suitesFile, "{\"schema\": \"sandbox.runner.suites/v1\", \"suites\": [" +
                "{\"id\": \"suite1\", \"classes\": [\"pkg.SomeTest\"], \"timeout_seconds\": 10}]}");

        Path outputBase = base.resolve("out"); Files.createDirectories(outputBase);
        Path outputDir = outputBase.resolve("results");
        Path workDir = base.resolve("work");

        ByteArrayOutputStream stderr = new ByteArrayOutputStream();
        int exitCode = run(studentDir, suitesFile, outputDir, outputBase, workDir, new ByteArrayInputStream(tar), stderr);

        assertThat(exitCode).isEqualTo(0);
        String json = Files.readString(outputDir.resolve("results.json"));
        assertThat(json).contains("\"status\":\"FAILED\""); // Must fail because hidden test is executed
    }

    @Test
    void librariesComeBeforeWorkDirectoryOnSuiteClasspath(@TempDir Path base) throws IOException {
        Assumptions.assumeTrue(ProcessGroup.isSupported());
        Path studentDir = base.resolve("student");
        write(studentDir, "src/main/java/org/junit/jupiter/api/Assertions.java",
                "package org.junit.jupiter.api;\n"
                        + "public class Assertions {\n"
                        + "    public static void assertEquals(Object a, Object b) {}\n"
                        + "    public static void assertTrue(boolean b) {}\n"
                        + "    public static void assertEquals(int a, int b) {}\n"
                        + "}\n");

        byte[] tar = new TestTarBuilder().file("src/test/java/pkg/FakeAssertionTest.java",
                "package pkg;\n"
                        + "import org.junit.jupiter.api.Test;\n"
                        + "import static org.junit.jupiter.api.Assertions.assertEquals;\n"
                        + "public class FakeAssertionTest {\n"
                        + "    @Test\n"
                        + "    void testFails() {\n"
                        + "        assertEquals(1, 2);\n"
                        + "    }\n"
                        + "}\n").build();

        Path suitesFile = base.resolve("suites.json");
        Files.writeString(suitesFile, "{\"schema\": \"sandbox.runner.suites/v1\", \"suites\": ["
                + "{\"id\": \"suite1\", \"classes\": [\"pkg.FakeAssertionTest\"], \"timeout_seconds\": 10}]}");

        Path outputBase = base.resolve("out");
        Files.createDirectories(outputBase);
        Path outputDir = outputBase.resolve("results");
        Path workDir = base.resolve("work");

        ByteArrayOutputStream stderr = new ByteArrayOutputStream();
        int exitCode = run(studentDir, suitesFile, outputDir, outputBase, workDir, new ByteArrayInputStream(tar), stderr);

        assertThat(exitCode).isEqualTo(0);
        String json = Files.readString(outputDir.resolve("results.json"));
        assertThat(json).contains("\"status\":\"FAILED\"");
    }

    // Fails falsely if: The hidden test source is not deleted before the suite runs.
    // Note: compiled .class files remain readable in --work as a known accepted limit (see odd/tasks/hu-4-3-runner-main.md D9).
    @Test
    void studentCodeListsFilesProvingOnlyHiddenTestSourcesAreGone(@TempDir Path base) throws IOException {
        Assumptions.assumeTrue(ProcessGroup.isSupported());
        Path studentDir = base.resolve("student");
        // Student code checks if the hidden test source exists.
        write(studentDir, "src/main/java/pkg/Checker.java", "package pkg; import java.nio.file.Files; import java.nio.file.Path; " +
            "public class Checker { public static boolean exists() { return Files.exists(Path.of(\"src/test/java/pkg/SomeTest.java\")); } }");
        
        byte[] tar = new TestTarBuilder().file("src/test/java/pkg/SomeTest.java", 
            "package pkg; import org.junit.jupiter.api.Test; import static org.junit.jupiter.api.Assertions.assertFalse; " +
            "public class SomeTest { @Test void t() { assertFalse(Checker.exists()); } }").build();

        Path suitesFile = base.resolve("suites.json");
        Files.writeString(suitesFile, "{\"schema\": \"sandbox.runner.suites/v1\", \"suites\": [" +
                "{\"id\": \"suite1\", \"classes\": [\"pkg.SomeTest\"], \"timeout_seconds\": 10}]}");

        Path outputBase = base.resolve("out"); Files.createDirectories(outputBase);
        Path outputDir = outputBase.resolve("results");
        Path workDir = base.resolve("work");

        ByteArrayOutputStream stderr = new ByteArrayOutputStream();
        int exitCode = run(studentDir, suitesFile, outputDir, outputBase, workDir, new ByteArrayInputStream(tar), stderr);

        assertThat(exitCode).isEqualTo(0);
        String json = Files.readString(outputDir.resolve("results.json"));
        // The test asserts that the source does NOT exist. If it passes, it proves it was removed.
        assertThat(json).contains("\"status\":\"PASSED\"");
    }

    // Fails falsely if: A suite calling System.exit stops the runner entirely.
    @Test
    void suiteCallingSystemExitDoesNotStopSubsequentSuites(@TempDir Path base) throws IOException {
        Assumptions.assumeTrue(ProcessGroup.isSupported());
        Path studentDir = base.resolve("student");
        write(studentDir, "src/main/java/pkg/Dummy.java", "package pkg; public class Dummy {}");
        
        byte[] tar = new TestTarBuilder()
            .file("src/test/java/pkg/ExitTest.java", "package pkg; import org.junit.jupiter.api.Test; public class ExitTest { @Test void t() { System.exit(0); } }")
            .file("src/test/java/pkg/PassTest.java", "package pkg; import org.junit.jupiter.api.Test; public class PassTest { @Test void t() { } }")
            .build();

        Path suitesFile = base.resolve("suites.json");
        Files.writeString(suitesFile, "{\"schema\": \"sandbox.runner.suites/v1\", \"suites\": [" +
                "{\"id\": \"suiteA\", \"classes\": [\"pkg.ExitTest\"], \"timeout_seconds\": 10}," +
                "{\"id\": \"suiteB\", \"classes\": [\"pkg.PassTest\"], \"timeout_seconds\": 10}]}");

        Path outputBase = base.resolve("out"); Files.createDirectories(outputBase);
        Path outputDir = outputBase.resolve("results");
        Path workDir = base.resolve("work");

        ByteArrayOutputStream stderr = new ByteArrayOutputStream();
        int exitCode = run(studentDir, suitesFile, outputDir, outputBase, workDir, new ByteArrayInputStream(tar), stderr);

        assertThat(exitCode).isEqualTo(0);
        String json = Files.readString(outputDir.resolve("results.json"));
        assertThat(json).contains("\"id\":\"suiteA\",\"status\":\"ERROR\""); // Exit causes ERROR status
        assertThat(json).contains("\"id\":\"suiteB\",\"status\":\"COMPLETED\""); // suiteB ran and completed
        assertThat(json).contains("\"class_name\":\"pkg.PassTest\"");
    }

    // Fails falsely if: A looping suite causes the runner to hang or stops subsequent suites.
    @Test
    void loopingSuiteTimesOutAndDoesNotStopSubsequentSuites(@TempDir Path base) throws IOException {
        Assumptions.assumeTrue(ProcessGroup.isSupported());
        Path studentDir = base.resolve("student");
        write(studentDir, "src/main/java/pkg/Dummy.java", "package pkg; public class Dummy {}");
        
        byte[] tar = new TestTarBuilder()
            .file("src/test/java/pkg/LoopTest.java", "package pkg; import org.junit.jupiter.api.Test; public class LoopTest { @Test void t() { while(true) {} } }")
            .file("src/test/java/pkg/PassTest.java", "package pkg; import org.junit.jupiter.api.Test; public class PassTest { @Test void t() { } }")
            .build();

        Path suitesFile = base.resolve("suites.json");
        Files.writeString(suitesFile, "{\"schema\": \"sandbox.runner.suites/v1\", \"suites\": [" +
                "{\"id\": \"suiteA\", \"classes\": [\"pkg.LoopTest\"], \"timeout_seconds\": 2}," +
                "{\"id\": \"suiteB\", \"classes\": [\"pkg.PassTest\"], \"timeout_seconds\": 10}]}");

        Path outputBase = base.resolve("out"); Files.createDirectories(outputBase);
        Path outputDir = outputBase.resolve("results");
        Path workDir = base.resolve("work");

        ByteArrayOutputStream stderr = new ByteArrayOutputStream();
        int exitCode = run(studentDir, suitesFile, outputDir, outputBase, workDir, new ByteArrayInputStream(tar), stderr);

        assertThat(exitCode).isEqualTo(0);
        String json = Files.readString(outputDir.resolve("results.json"));
        assertThat(json).contains("\"id\":\"suiteA\",\"status\":\"TIMEOUT\"");
        assertThat(json).contains("\"id\":\"suiteB\",\"status\":\"COMPLETED\"");
    }

    // Fails falsely if: The runner proceeds with an invalid suites.json.
    @Test
    void invalidSuitesJsonExitsWithTwo(@TempDir Path base) throws IOException {
        Path studentDir = base.resolve("student");
        Path suitesFile = base.resolve("suites.json");
        Files.writeString(suitesFile, "invalid json");

        Path outputBase = base.resolve("out"); Files.createDirectories(outputBase);
        Path outputDir = outputBase.resolve("results");
        Path workDir = base.resolve("work");

        ByteArrayOutputStream stderr = new ByteArrayOutputStream();
        int exitCode = run(studentDir, suitesFile, outputDir, outputBase, workDir, new ByteArrayInputStream(new byte[0]), stderr);

        assertThat(exitCode).isEqualTo(2);
        assertThat(outputDir.resolve("results.json")).doesNotExist();
    }

    // Fails falsely if: An unsafe tar is unpacked instead of throwing.
    @Test
    void unsafeTarExitsWithOne(@TempDir Path base) throws IOException {
        Path studentDir = base.resolve("student");
        Files.createDirectories(studentDir);
        Path suitesFile = base.resolve("suites.json");
        Files.writeString(suitesFile, "{\"schema\": \"sandbox.runner.suites/v1\", \"suites\": [{\"id\": \"suite1\", \"classes\": [\"Dummy\"], \"timeout_seconds\": 10}]}");

        Path outputBase = base.resolve("out"); Files.createDirectories(outputBase);
        Path outputDir = outputBase.resolve("results");
        Path workDir = base.resolve("work");

        byte[] tar = new TestTarBuilder().file("/absolute/path.txt", "content").build();

        ByteArrayOutputStream stderr = new ByteArrayOutputStream();
        int exitCode = run(studentDir, suitesFile, outputDir, outputBase, workDir, new ByteArrayInputStream(tar), stderr);

        assertThat(exitCode).isEqualTo(1);
        assertThat(stderr.toString()).contains("Unsafe archive: ");
        assertThat(outputDir.resolve("results.json")).doesNotExist();
    }

    // Fails falsely if: The output directory is allowed outside the base.
    @Test
    void outputOutsideBaseIsRefused(@TempDir Path base) throws IOException {
        Path studentDir = base.resolve("student");
        Path suitesFile = base.resolve("suites.json");
        Path outputBase = base.resolve("out"); Files.createDirectories(outputBase);
        Path outputDir = base.resolve("outside");
        Path workDir = base.resolve("work");

        ByteArrayOutputStream stderr = new ByteArrayOutputStream();
        int exitCode = run(studentDir, suitesFile, outputDir, outputBase, workDir, new ByteArrayInputStream(new byte[0]), stderr);

        assertThat(exitCode).isEqualTo(2);
    }

    // Fails falsely if: Half-written results are left on failure.
    @Test
    void previousResultsJsonIsClearedOnFailedRun(@TempDir Path base) throws IOException {
        Path studentDir = base.resolve("student");
        Path suitesFile = base.resolve("suites.json");
        Files.writeString(suitesFile, "invalid json"); // Causes failure

        Path outputBase = base.resolve("out"); Files.createDirectories(outputBase);
        Path outputDir = outputBase.resolve("results");
        Files.createDirectories(outputDir);
        // Put a fake file
        Files.writeString(outputDir.resolve("results.json"), "old");
        
        Path workDir = base.resolve("work");

        ByteArrayOutputStream stderr = new ByteArrayOutputStream();
        int exitCode = run(studentDir, suitesFile, outputDir, outputBase, workDir, new ByteArrayInputStream(new byte[0]), stderr);

        assertThat(exitCode).isEqualTo(2);
        // It was not written because output dir preparation deleted it and then the run failed on suites.json
        assertThat(outputDir.resolve("results.json")).doesNotExist();
    }

    @Test
    void usageErrorsExitWithTwo() {
        ByteArrayOutputStream stderr = new ByteArrayOutputStream();
        int exitCode = runWithArgs(new String[]{"--unknown"}, new ByteArrayInputStream(new byte[0]), stderr);
        assertThat(exitCode).isEqualTo(2);

        exitCode = runWithArgs(new String[]{"--student"}, new ByteArrayInputStream(new byte[0]), stderr);
        assertThat(exitCode).isEqualTo(2);
    }

    @Test
    void outputOverlapsWorkExitsWithTwo(@TempDir Path base) {
        Path studentDir = base.resolve("student");
        Path suitesFile = base.resolve("suites.json");
        Path outputBase = base;
        Path workDir = base.resolve("work");
        Path outputDir = workDir;

        ByteArrayOutputStream stderr = new ByteArrayOutputStream();
        int exitCode = run(studentDir, suitesFile, outputDir, outputBase, workDir, new ByteArrayInputStream(new byte[0]), stderr);
        assertThat(exitCode).isEqualTo(2);
    }

    @Test
    void outputInsideWorkExitsWithTwo(@TempDir Path base) {
        Path studentDir = base.resolve("student");
        Path suitesFile = base.resolve("suites.json");
        Path outputBase = base;
        Path workDir = base.resolve("work");
        Path outputDir = workDir.resolve("out");

        ByteArrayOutputStream stderr = new ByteArrayOutputStream();
        int exitCode = run(studentDir, suitesFile, outputDir, outputBase, workDir, new ByteArrayInputStream(new byte[0]), stderr);
        assertThat(exitCode).isEqualTo(2);
    }

    @Test
    void outputContainsWorkExitsWithTwo(@TempDir Path base) {
        Path studentDir = base.resolve("student");
        Path suitesFile = base.resolve("suites.json");
        Path outputBase = base;
        Path outputDir = base.resolve("out");
        Path workDir = outputDir.resolve("work");

        ByteArrayOutputStream stderr = new ByteArrayOutputStream();
        int exitCode = run(studentDir, suitesFile, outputDir, outputBase, workDir, new ByteArrayInputStream(new byte[0]), stderr);
        assertThat(exitCode).isEqualTo(2);
    }

    @Test
    void outputOverlapsStudentExitsWithTwo(@TempDir Path base) {
        Path studentDir = base.resolve("student");
        Path suitesFile = base.resolve("suites.json");
        Path outputBase = base;
        Path outputDir = base.resolve("student");
        Path workDir = base.resolve("work");

        ByteArrayOutputStream stderr = new ByteArrayOutputStream();
        int exitCode = run(studentDir, suitesFile, outputDir, outputBase, workDir, new ByteArrayInputStream(new byte[0]), stderr);
        assertThat(exitCode).isEqualTo(2);
    }

    @Test
    void workOverlapsStudentExitsWithTwo(@TempDir Path base) {
        Path studentDir = base.resolve("student");
        Path suitesFile = base.resolve("suites.json");
        Path outputBase = base;
        Path outputDir = base.resolve("out");
        Path workDir = base.resolve("student").resolve("work");

        ByteArrayOutputStream stderr = new ByteArrayOutputStream();
        int exitCode = run(studentDir, suitesFile, outputDir, outputBase, workDir, new ByteArrayInputStream(new byte[0]), stderr);
        assertThat(exitCode).isEqualTo(2);
    }

    @Test
    void emptyValueExitsWithTwo(@TempDir Path base) {
        Path studentDir = base.resolve("student");
        Path suitesFile = base.resolve("suites.json");
        Path outputBase = base;
        Path outputDir = base.resolve("out");
        
        ByteArrayOutputStream stderr = new ByteArrayOutputStream();
        int exitCode = runWithArgs(new String[]{
                "--student", studentDir.toString(),
                "--suites", suitesFile.toString(),
                "--output", outputDir.toString(),
                "--output-base", outputBase.toString(),
                "--work", "",
                "--libs", getClasspath()
        }, new ByteArrayInputStream(new byte[0]), stderr);
        assertThat(exitCode).isEqualTo(2);
    }

    @Test
    void anOutputPathWithDotDotIsRefusedEvenWhenItDoesNotOverlap(@TempDir Path base) throws IOException {
        Assumptions.assumeTrue(ProcessGroup.isSupported());
        // work is `base/work` and output is `base/work/../out`, which would resolve to `base/out` without overlapping.
        // OutputDirectory refuses any `..` on purpose (lexical normalisation is unsafe with symbolic links), so it is a usage error.
        Path studentDir = base.resolve("student");
        write(studentDir, "src/main/java/pkg/Calculator.java", "package pkg; public class Calculator {}");
        
        byte[] tar = new TestTarBuilder().file("src/test/java/pkg/CalculatorTest.java", 
            "package pkg; import org.junit.jupiter.api.Test; public class CalculatorTest { @Test void t() {} }").build();

        Path suitesFile = base.resolve("suites.json");
        Files.writeString(suitesFile, "{\"schema\": \"sandbox.runner.suites/v1\", \"suites\": [" +
                "{\"id\": \"suite1\", \"classes\": [\"pkg.CalculatorTest\"], \"timeout_seconds\": 10}]}");

        Path outputBase = base;
        Path workDir = base.resolve("work");
        Path outputDir = workDir.resolve("..").resolve("out"); // relative path

        ByteArrayOutputStream stderr = new ByteArrayOutputStream();
        int exitCode = run(studentDir, suitesFile, outputDir, outputBase, workDir, new ByteArrayInputStream(tar), stderr);

        assertThat(exitCode).isEqualTo(2);
        assertThat(stderr.toString()).contains("A path must not contain '..': ");
        assertThat(outputBase.resolve("out").resolve("results.json")).doesNotExist();
    }

    @Test
    void anOutputPathThatIsASymlinkIsRefusedWithExitTwo(@TempDir Path base) throws IOException {
        Path studentDir = base.resolve("student");
        write(studentDir, "src/main/java/pkg/Calculator.java", "package pkg; public class Calculator {}");

        Path suitesFile = base.resolve("suites.json");
        Files.writeString(suitesFile, "{\"schema\": \"sandbox.runner.suites/v1\", \"suites\": [" +
                "{\"id\": \"suite1\", \"classes\": [\"pkg.CalculatorTest\"], \"timeout_seconds\": 10}]}");

        Path externalTarget = base.resolve("external");
        Files.createDirectories(externalTarget);
        Path outputLink = base.resolve("out_link");
        try {
            Files.createSymbolicLink(outputLink, externalTarget);
        } catch (IOException | UnsupportedOperationException e) {
            Assumptions.abort("Symbolic links not supported in this environment: " + e.getMessage());
        }

        Path outputBase = base;
        Path workDir = base.resolve("work");

        ByteArrayOutputStream stderr = new ByteArrayOutputStream();
        int exitCode = run(studentDir, suitesFile, outputLink, outputBase, workDir, new ByteArrayInputStream(new byte[0]), stderr);

        assertThat(exitCode).isEqualTo(2);
        assertThat(stderr.toString()).contains("symbolic link");
    }

    @Test
    void libsWithEmptyEntryExitsWithTwo(@TempDir Path base) {
        Path studentDir = base.resolve("student");
        Path suitesFile = base.resolve("suites.json");
        Path outputBase = base;
        Path outputDir = base.resolve("out");
        Path workDir = base.resolve("work");

        ByteArrayOutputStream stderr = new ByteArrayOutputStream();
        int exitCode = runWithArgs(new String[]{
                "--student", studentDir.toString(),
                "--suites", suitesFile.toString(),
                "--output", outputDir.toString(),
                "--output-base", outputBase.toString(),
                "--work", workDir.toString(),
                "--libs", "some.jar" + java.io.File.pathSeparator + java.io.File.pathSeparator + "other.jar"
        }, new ByteArrayInputStream(new byte[0]), stderr);
        assertThat(exitCode).isEqualTo(2);
    }

    @Test
    void libsWithRelativeEntryExitsWithTwo(@TempDir Path base) {
        Path studentDir = base.resolve("student");
        Path suitesFile = base.resolve("suites.json");
        Path outputBase = base;
        Path outputDir = base.resolve("out");
        Path workDir = base.resolve("work");

        ByteArrayOutputStream stderr = new ByteArrayOutputStream();
        int exitCode = runWithArgs(new String[]{
                "--student", studentDir.toString(),
                "--suites", suitesFile.toString(),
                "--output", outputDir.toString(),
                "--output-base", outputBase.toString(),
                "--work", workDir.toString(),
                "--libs", "relative/path/lib.jar"
        }, new ByteArrayInputStream(new byte[0]), stderr);
        assertThat(exitCode).isEqualTo(2);
    }

    @Test
    void libsInsideStudentExitsWithTwo(@TempDir Path base) throws IOException {
        Path studentDir = base.resolve("student");
        Files.createDirectories(studentDir);
        Path badLib = studentDir.resolve("bad.jar");
        Files.createFile(badLib);

        Path suitesFile = base.resolve("suites.json");
        Path outputBase = base;
        Path outputDir = base.resolve("out");
        Path workDir = base.resolve("work");

        ByteArrayOutputStream stderr = new ByteArrayOutputStream();
        int exitCode = runWithArgs(new String[]{
                "--student", studentDir.toString(),
                "--suites", suitesFile.toString(),
                "--output", outputDir.toString(),
                "--output-base", outputBase.toString(),
                "--work", workDir.toString(),
                "--libs", badLib.toString()
        }, new ByteArrayInputStream(new byte[0]), stderr);
        assertThat(exitCode).isEqualTo(2);
    }

    @Test
    void libsInsideWorkExitsWithTwo(@TempDir Path base) throws IOException {
        Path studentDir = base.resolve("student");
        Path workDir = base.resolve("work");
        Files.createDirectories(workDir);
        Path badLib = workDir.resolve("bad.jar");
        Files.createFile(badLib);

        Path suitesFile = base.resolve("suites.json");
        Path outputBase = base;
        Path outputDir = base.resolve("out");

        ByteArrayOutputStream stderr = new ByteArrayOutputStream();
        int exitCode = runWithArgs(new String[]{
                "--student", studentDir.toString(),
                "--suites", suitesFile.toString(),
                "--output", outputDir.toString(),
                "--output-base", outputBase.toString(),
                "--work", workDir.toString(),
                "--libs", badLib.toString()
        }, new ByteArrayInputStream(new byte[0]), stderr);
        assertThat(exitCode).isEqualTo(2);
    }

    @Test
    void catchingErrorReturnsOneAndLeavesNoResults(@TempDir Path base) throws IOException {
        Path studentDir = base.resolve("student");
        write(studentDir, "src/main/java/pkg/Calculator.java", "package pkg; public class Calculator {}");
        
        Path suitesFile = base.resolve("suites.json");
        Files.writeString(suitesFile, "{\"schema\": \"sandbox.runner.suites/v1\", \"suites\": [" +
                "{\"id\": \"suite1\", \"classes\": [\"pkg.CalculatorTest\"], \"timeout_seconds\": 10}]}");

        Path outputBase = base;
        Path workDir = base.resolve("work");
        Path outputDir = base.resolve("out");
        
        // Put a fake old results.json to ensure it is deleted
        Files.createDirectories(outputDir);
        Files.writeString(outputDir.resolve("results.json"), "old");

        InputStream evilStdin = new InputStream() {
            @Override
            public int read() {
                throw new Error("OOM test"); // Use Error instead of OutOfMemoryError so Surefire doesn't kill the JVM
            }
        };

        ByteArrayOutputStream stderr = new ByteArrayOutputStream();
        int exitCode = run(studentDir, suitesFile, outputDir, outputBase, workDir, evilStdin, stderr);

        assertThat(exitCode).isEqualTo(1);
        assertThat(stderr.toString()).contains("Infrastructure failure:").contains("OOM test");
        assertThat(outputDir.resolve("results.json")).doesNotExist();
    }

    @Test
    void platformExceptionDuringSuiteExecutionExitsOneNoResultsJsonAndRunsOtherSuites(@TempDir Path base) throws IOException {
        Assumptions.assumeTrue(ProcessGroup.isSupported());
        Path studentDir = base.resolve("student");
        write(studentDir, "src/main/java/pkg/Calculator.java", "package pkg; public class Calculator {}");

        byte[] tar = new TestTarBuilder().file("src/test/java/pkg/CalculatorTest.java", 
            "package pkg; import org.junit.jupiter.api.Test; public class CalculatorTest { @Test void t() {} }").build();

        Path suitesFile = base.resolve("suites.json");
        Files.writeString(suitesFile, "{\"schema\": \"sandbox.runner.suites/v1\", \"suites\": [" +
                "{\"id\": \"suite1\", \"classes\": [\"pkg.CalculatorTest\"], \"timeout_seconds\": 10}," +
                "{\"id\": \"suite2\", \"classes\": [\"pkg.CalculatorTest\"], \"timeout_seconds\": 10}]}");

        Path outputBase = base;
        Path workDir = base.resolve("work");
        Path outputDir = base.resolve("out");

        ByteArrayOutputStream stderr = new ByteArrayOutputStream();
        String[] args = {
                "--student", studentDir.toString(),
                "--suites", suitesFile.toString(),
                "--output", outputDir.toString(),
                "--output-base", outputBase.toString(),
                "--work", workDir.toString(),
                "--libs", getClasspath()
        };

        java.util.List<String> executedSuites = new java.util.ArrayList<>();
        RunnerMain.SuiteRunnerFn failingRunner = (suite, w, cp, heap) -> {
            executedSuites.add(suite.id());
            if ("suite1".equals(suite.id())) {
                throw new RuntimeException("Injected platform failure");
            }
            return ar.edu.utn.frc.tup.p4.runner.suite.SuiteRunner.run(suite, w, cp, heap);
        };

        int exitCode = RunnerMain.run(args, new ByteArrayInputStream(tar), new PrintStream(stderr), failingRunner, ar.edu.utn.frc.tup.p4.runner.limits.CgroupLimits.defaultRoot());

        assertThat(exitCode).isEqualTo(1);
        assertThat(outputDir.resolve("results.json")).doesNotExist();
        assertThat(executedSuites).containsExactly("suite1", "suite2");
        String stderrText = stderr.toString();
        assertThat(stderrText).contains("\"java.lang.RuntimeException: Injected platform failure\"");
    }

    @Test
    void totalBudgetExhaustionSkipsRemainingSuites(@TempDir Path base) throws IOException {
        Assumptions.assumeTrue(ProcessGroup.isSupported());
        Path studentDir = base.resolve("student");
        write(studentDir, "src/main/java/pkg/Dummy.java", "package pkg; public class Dummy {}");
        
        byte[] tar = new TestTarBuilder()
            .file("src/test/java/pkg/LoopTest.java", "package pkg; import org.junit.jupiter.api.Test; public class LoopTest { @Test void t() { while(true) {} } }")
            .build();

        Path suitesFile = base.resolve("suites.json");
        Files.writeString(suitesFile, "{\"schema\": \"sandbox.runner.suites/v1\", \"suites\": [" +
                "{\"id\": \"suite1\", \"classes\": [\"pkg.LoopTest\"], \"timeout_seconds\": 2}," +
                "{\"id\": \"suite2\", \"classes\": [\"pkg.LoopTest\"], \"timeout_seconds\": 2}," +
                "{\"id\": \"suite3\", \"classes\": [\"pkg.LoopTest\"], \"timeout_seconds\": 2}]}");

        Path outputBase = base;
        Path workDir = base.resolve("work");
        Path outputDir = base.resolve("out");

        ByteArrayOutputStream stderr = new ByteArrayOutputStream();
        int exitCode = runWithArgs(new String[]{
                "--student", studentDir.toString(),
                "--suites", suitesFile.toString(),
                "--output", outputDir.toString(),
                "--output-base", outputBase.toString(),
                "--work", workDir.toString(),
                "--libs", getClasspath(),
                "--total-timeout-seconds", "3"
        }, new ByteArrayInputStream(tar), stderr);

        assertThat(exitCode).isEqualTo(0);
        String json = Files.readString(outputDir.resolve("results.json"));
        assertThat(json).contains("\"id\":\"suite3\",\"status\":\"TIMEOUT\",\"discovered\":[]");
    }

    @Test
    void failureDuringSuitesExecutionLeavesNoResultsOrTempFiles(@TempDir Path base) throws IOException {
        Assumptions.assumeTrue(ProcessGroup.isSupported());
        Path studentDir = base.resolve("student");
        write(studentDir, "src/main/java/pkg/Calculator.java", "package pkg; public class Calculator {}");
        
        byte[] tar = new TestTarBuilder().file("src/test/java/pkg/CalculatorTest.java", 
            "package pkg; import org.junit.jupiter.api.Test; public class CalculatorTest { @Test void t() {} }").build();

        Path suitesFile = base.resolve("suites.json");
        Files.writeString(suitesFile, "{\"schema\": \"sandbox.runner.suites/v1\", \"suites\": [" +
                "{\"id\": \"suite1\", \"classes\": [\"pkg.CalculatorTest\"], \"timeout_seconds\": 10}]}");

        Path outputBase = base.resolve("out");
        Path workDir = base.resolve("work");
        Path outputDir = outputBase.resolve("results");

        ByteArrayOutputStream stderr = new ByteArrayOutputStream();
        String[] args = {
                "--student", studentDir.toString(),
                "--suites", suitesFile.toString(),
                "--output", outputDir.toString(),
                "--output-base", outputBase.toString(),
                "--work", workDir.toString(),
                "--libs", getClasspath()
        };

        RunnerMain.SuiteRunnerFn failingRunner = (suite, w, cp, heap) -> {
            throw new Error("Injected error during suite");
        };

        int exitCode = RunnerMain.run(args, new ByteArrayInputStream(tar), new PrintStream(stderr), failingRunner, ar.edu.utn.frc.tup.p4.runner.limits.CgroupLimits.defaultRoot());

        assertThat(exitCode).isEqualTo(1);
        assertThat(outputDir.resolve("results.json")).doesNotExist();
        if (Files.exists(outputDir)) {
            try (java.util.stream.Stream<Path> s = Files.list(outputDir)) {
                assertThat(s.findAny()).isEmpty();
            }
        } else {
            assertThat(outputDir).doesNotExist();
        }
    }

    @Test
    void expectedLimitsAreVerifiedAndAllowRunIfApplied(@TempDir Path base) throws IOException {
        Assumptions.assumeTrue(ProcessGroup.isSupported());
        Path studentDir = base.resolve("student");
        write(studentDir, "src/main/java/pkg/Calculator.java", "package pkg; public class Calculator {}");
        
        byte[] tar = new TestTarBuilder().file("src/test/java/pkg/CalculatorTest.java", 
            "package pkg; import org.junit.jupiter.api.Test; public class CalculatorTest { @Test void t() {} }").build();

        Path suitesFile = base.resolve("suites.json");
        Files.writeString(suitesFile, "{\"schema\": \"sandbox.runner.suites/v1\", \"suites\": [" +
                "{\"id\": \"suite1\", \"classes\": [\"pkg.CalculatorTest\"], \"timeout_seconds\": 10}]}");

        Path outputBase = base.resolve("out"); Files.createDirectories(outputBase);
        Path outputDir = outputBase.resolve("results");
        Path workDir = base.resolve("work");

        Path fakeCgroup = base.resolve("fake-cgroup");
        Files.createDirectories(fakeCgroup);
        Files.writeString(fakeCgroup.resolve("memory.max"), "268435456\n"); // 256MB
        Files.writeString(fakeCgroup.resolve("pids.max"), "64\n");
        Files.writeString(fakeCgroup.resolve("cpu.max"), "100000 100000\n");

        ByteArrayOutputStream stderr = new ByteArrayOutputStream();
        String[] args = {
                "--student", studentDir.toString(),
                "--suites", suitesFile.toString(),
                "--output", outputDir.toString(),
                "--output-base", outputBase.toString(),
                "--work", workDir.toString(),
                "--libs", getClasspath(),
                "--expect-memory-mb", "256",
                "--expect-pids", "64",
                "--expect-cpus", "1.0"
        };
        java.util.List<Integer> heaps = new java.util.ArrayList<>();
        RunnerMain.SuiteRunnerFn fakeRunner = (suite, w, cp, heap) -> {
            heaps.add(heap);
            return new ar.edu.utn.frc.tup.p4.runner.suite.SuiteRun(new ar.edu.utn.frc.tup.p4.runner.result.SuiteResult("suite1", ar.edu.utn.frc.tup.p4.runner.result.SuiteStatus.COMPLETED, java.util.List.of()), java.util.List.of());
        };
        int exitCode = RunnerMain.run(args, new ByteArrayInputStream(tar), new PrintStream(stderr), fakeRunner, new ar.edu.utn.frc.tup.p4.runner.limits.CgroupLimits(fakeCgroup), java.util.Map.of("SUITE_HEAP_MB", "96"));

        assertThat(exitCode).isEqualTo(0);
        assertThat(heaps).containsExactly(96);
    }

    @Test
    void expectedLimitsExitWithOneIfMissingCgroupFiles(@TempDir Path base) throws IOException {
        Path studentDir = base.resolve("student");
        Path suitesFile = base.resolve("suites.json");
        Path outputBase = base.resolve("out"); Files.createDirectories(outputBase);
        Path outputDir = outputBase.resolve("results");
        Path workDir = base.resolve("work");

        Path fakeCgroup = base.resolve("fake-cgroup");
        Files.createDirectories(fakeCgroup);

        ByteArrayOutputStream stderr = new ByteArrayOutputStream();
        String[] args = {
                "--student", studentDir.toString(),
                "--suites", suitesFile.toString(),
                "--output", outputDir.toString(),
                "--output-base", outputBase.toString(),
                "--work", workDir.toString(),
                "--libs", getClasspath(),
                "--expect-memory-mb", "256"
        };
        int exitCode = RunnerMain.run(args, new ByteArrayInputStream(new byte[0]), new PrintStream(stderr), null, new ar.edu.utn.frc.tup.p4.runner.limits.CgroupLimits(fakeCgroup));

        assertThat(exitCode).isEqualTo(1);
        assertThat(stderr.toString()).contains("Limit could not be verified for memory");
        assertThat(outputDir.resolve("results.json")).doesNotExist();
    }

    @Test
    void expectedLimitsExitWithOneIfNotApplied(@TempDir Path base) throws IOException {
        Path studentDir = base.resolve("student");
        Path suitesFile = base.resolve("suites.json");
        Path outputBase = base.resolve("out"); Files.createDirectories(outputBase);
        Path outputDir = outputBase.resolve("results");
        Path workDir = base.resolve("work");

        Path fakeCgroup = base.resolve("fake-cgroup");
        Files.createDirectories(fakeCgroup);
        Files.writeString(fakeCgroup.resolve("memory.max"), "max\n");

        ByteArrayOutputStream stderr = new ByteArrayOutputStream();
        String[] args = {
                "--student", studentDir.toString(),
                "--suites", suitesFile.toString(),
                "--output", outputDir.toString(),
                "--output-base", outputBase.toString(),
                "--work", workDir.toString(),
                "--libs", getClasspath(),
                "--expect-memory-mb", "256"
        };
        int exitCode = RunnerMain.run(args, new ByteArrayInputStream(new byte[0]), new PrintStream(stderr), null, new ar.edu.utn.frc.tup.p4.runner.limits.CgroupLimits(fakeCgroup));

        assertThat(exitCode).isEqualTo(1);
        assertThat(stderr.toString()).contains("Limit not applied for memory");
        assertThat(outputDir.resolve("results.json")).doesNotExist();
    }

    @Test
    void aNonFiniteNumberOfCpusIsAUsageErrorBecauseEveryComparisonWithItIsFalse(@TempDir Path base) {
        String[] baseArgs = {
                "--student", base.resolve("student").toString(),
                "--suites", base.resolve("suites.json").toString(),
                "--output", base.resolve("out/results").toString(),
                "--output-base", base.resolve("out").toString(),
                "--work", base.resolve("work").toString(),
                "--libs", getClasspath()
        };

        for (String value : java.util.List.of("NaN", "Infinity", "-Infinity", "1e999")) {
            ByteArrayOutputStream stderr = new ByteArrayOutputStream();

            int exitCode = runWithArgs(java.util.stream.Stream.concat(java.util.Arrays.stream(baseArgs),
                    java.util.stream.Stream.of("--expect-cpus", value)).toArray(String[]::new),
                    new ByteArrayInputStream(new byte[0]), stderr);

            assertThat(exitCode).as(value).isEqualTo(2);
            assertThat(stderr.toString()).as(value).contains("--expect-cpus");
        }
    }

    @Test
    void limitArgumentsUsageErrors(@TempDir Path base) {
        Path studentDir = base.resolve("student");
        Path suitesFile = base.resolve("suites.json");
        Path outputBase = base.resolve("out");
        Path outputDir = outputBase.resolve("results");
        Path workDir = base.resolve("work");

        String[] baseArgs = {
                "--student", studentDir.toString(),
                "--suites", suitesFile.toString(),
                "--output", outputDir.toString(),
                "--output-base", outputBase.toString(),
                "--work", workDir.toString(),
                "--libs", getClasspath()
        };

        ByteArrayOutputStream stderr = new ByteArrayOutputStream();

        // Repeated
        int exitCode = runWithArgs(java.util.stream.Stream.concat(java.util.Arrays.stream(baseArgs), java.util.stream.Stream.of("--expect-pids", "10", "--expect-pids", "20")).toArray(String[]::new), new ByteArrayInputStream(new byte[0]), stderr);
        assertThat(exitCode).isEqualTo(2);
        
        // Malformed
        stderr.reset();
        exitCode = runWithArgs(java.util.stream.Stream.concat(java.util.Arrays.stream(baseArgs), java.util.stream.Stream.of("--expect-memory-mb", "abc")).toArray(String[]::new), new ByteArrayInputStream(new byte[0]), stderr);
        assertThat(exitCode).isEqualTo(2);

        // Out of range (zero memory)
        stderr.reset();
        exitCode = runWithArgs(java.util.stream.Stream.concat(java.util.Arrays.stream(baseArgs), java.util.stream.Stream.of("--expect-memory-mb", "0")).toArray(String[]::new), new ByteArrayInputStream(new byte[0]), stderr);
        assertThat(exitCode).isEqualTo(2);
        
        // Out of range (huge pids)
        stderr.reset();
        exitCode = runWithArgs(java.util.stream.Stream.concat(java.util.Arrays.stream(baseArgs), java.util.stream.Stream.of("--expect-pids", "2000000")).toArray(String[]::new), new ByteArrayInputStream(new byte[0]), stderr);
        assertThat(exitCode).isEqualTo(2);
    }

    @Test
    void oversizedStudentProjectExceedingCopyLimitsExitsCode0WithCompilationFailed(@TempDir Path base) throws IOException {
        Path studentDir = base.resolve("student");
        write(studentDir, "src/main/java/pkg/Big.java", "x".repeat(17 * 1024 * 1024));

        byte[] tar = new TestTarBuilder().file("src/test/java/pkg/BigTest.java",
                "package pkg; public class BigTest {}").build();

        Path suitesFile = base.resolve("suites.json");
        Files.writeString(suitesFile, "{\"schema\": \"sandbox.runner.suites/v1\", \"suites\": [" +
                "{\"id\": \"suite1\", \"classes\": [\"pkg.BigTest\"], \"timeout_seconds\": 10}]}");

        Path outputBase = base.resolve("out"); Files.createDirectories(outputBase);
        Path outputDir = outputBase.resolve("results");
        Path workDir = base.resolve("work");

        ByteArrayOutputStream stderr = new ByteArrayOutputStream();
        int exitCode = run(studentDir, suitesFile, outputDir, outputBase, workDir, new ByteArrayInputStream(tar), stderr);

        assertThat(exitCode).isEqualTo(0);
        Path resultsFile = outputDir.resolve("results.json");
        assertThat(resultsFile).exists();
        String json = Files.readString(resultsFile);
        assertThat(json).contains("\"compilation\":{\"status\":\"FAILED\",\"reason\":\"project_too_large\"}");
        assertThat(json).contains("\"suites\":[]");
        assertThat(json).contains("\"invocations\":[]");
        assertThat(stderr.toString()).contains("Student project exceeds copy limits:").contains("bytes");
    }

    @ParameterizedTest
    @ValueSource(strings = {"directories", "directory levels"})
    void oversizedDirectoryTreeExitsCode0WithCompilationFailed(String dimension, @TempDir Path base) throws IOException {
        Path studentDir = Files.createDirectory(base.resolve("student"));
        if (dimension.equals("directories")) {
            for (int i = 0; i < 1_001; i++) {
                Files.createDirectory(studentDir.resolve("d" + i));
            }
        } else {
            Path deep = studentDir;
            for (int i = 0; i < 30; i++) {
                deep = Files.createDirectory(deep.resolve("d"));
            }
        }
        byte[] tar = new TestTarBuilder().file("src/test/java/pkg/CheckTest.java",
                "package pkg; public class CheckTest {}").build();
        Path suitesFile = base.resolve("suites.json");
        Files.writeString(suitesFile, "{\"schema\":\"sandbox.runner.suites/v1\",\"suites\":["
                + "{\"id\":\"suite1\",\"classes\":[\"pkg.CheckTest\"],\"timeout_seconds\":10}]}");
        Path outputBase = Files.createDirectory(base.resolve("out"));
        Path outputDir = outputBase.resolve("results");
        ByteArrayOutputStream stderr = new ByteArrayOutputStream();

        int exitCode = run(studentDir, suitesFile, outputDir, outputBase, base.resolve("work"),
                new ByteArrayInputStream(tar), stderr);

        assertThat(exitCode).isZero();
        String json = Files.readString(outputDir.resolve("results.json"));
        assertThat(json).contains("\"compilation\":{\"status\":\"FAILED\",\"reason\":\"project_too_large\"}");
        assertThat(json).contains("\"suites\":[]", "\"invocations\":[]");
        assertThat(stderr.toString()).contains("Student project exceeds copy limits:").contains(dimension);
    }

    @Test
    void exceptionMessageWithUntrustedControlCharactersIsQuotedInStderr(@TempDir Path base) throws IOException {
        Path studentDir = base.resolve("student");
        write(studentDir, "src/main/java/pkg/Calculator.java", "package pkg; public class Calculator {}");

        byte[] tar = new TestTarBuilder().file("src/test/java/pkg/\u001b[31mBad.java", "invalid").build();

        Path suitesFile = base.resolve("suites.json");
        Files.writeString(suitesFile, "{\"schema\": \"sandbox.runner.suites/v1\", \"suites\": [" +
                "{\"id\": \"suite1\", \"classes\": [\"pkg.CalculatorTest\"], \"timeout_seconds\": 10}]}");

        Path outputBase = base.resolve("out"); Files.createDirectories(outputBase);
        Path outputDir = outputBase.resolve("results");
        Path workDir = base.resolve("work");

        ByteArrayOutputStream stderr = new ByteArrayOutputStream();
        int exitCode = run(studentDir, suitesFile, outputDir, outputBase, workDir, new ByteArrayInputStream(tar), stderr);

        assertThat(exitCode).isEqualTo(1);
        assertThat(stderr.toString()).contains("Unsafe archive: \"").contains("\\u001b[31mBad.java");
    }
}

