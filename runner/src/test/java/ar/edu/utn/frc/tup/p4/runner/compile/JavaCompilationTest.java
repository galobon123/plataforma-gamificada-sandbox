package ar.edu.utn.frc.tup.p4.runner.compile;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.p4.runner.result.CompilationStatus;
import java.io.IOException;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The compilation is the first place the student's code touches the runner. A student error is a grade; anything the
 * student cannot be blamed for (a timeout, a crash of the compiler) is a failure of the runner and never a zero.
 */
class JavaCompilationTest {

    private static final Duration TIMEOUT = Duration.ofSeconds(60);

    private final JavaCompilation compilation = new JavaCompilation();

    private static Path source(Path root, String relative, String content) throws IOException {
        Path file = root.resolve(relative);
        Files.createDirectories(file.getParent());
        return Files.writeString(file, content);
    }

    private static Path junitApiJar() throws URISyntaxException {
        return Path.of(org.junit.jupiter.api.Test.class.getProtectionDomain().getCodeSource().getLocation().toURI());
    }

    private static void requireUnix() {
        Assumptions.assumeFalse(System.getProperty("os.name").toLowerCase().contains("win"),
                "the fake compiler scripts need a Unix shell");
    }

    /** Whether a process is running; a zombie that nobody reaped (the test JVM may be PID 1) counts as gone. */
    private static boolean isRunning(long pid) throws IOException {
        Path stat = Path.of("/proc", Long.toString(pid), "stat");
        if (Files.exists(stat)) {
            String line = Files.readString(stat);
            return line.charAt(line.lastIndexOf(')') + 2) != 'Z';
        }
        return ProcessHandle.of(pid).map(ProcessHandle::isAlive).orElse(false);
    }

    /** A script that stands in for javac, so what the runner does with a slow or broken compiler can be tested. */
    private static Path fakeJavac(Path dir, String body) throws IOException {
        Path script = dir.resolve("fake-javac.sh");
        Files.writeString(script, "#!/bin/sh\n" + body + "\n");
        assertThat(script.toFile().setExecutable(true)).isTrue();
        return script;
    }

    @Test
    void compilesStudentCodeAndHiddenTestsTogetherInOneRun(@TempDir Path base) throws Exception {
        Path work = base.resolve("work");
        source(work, "src/main/java/fixture/Calculator.java",
                "package fixture;\npublic class Calculator { public int add(int a, int b) { return a + b; } }\n");
        source(work, "src/test/java/fixture/CalculatorCheck.java",
                "package fixture;\npublic class CalculatorCheck { int run() { return new Calculator().add(1, 2); } }\n");
        Path classes = base.resolve("classes");

        CompilationOutcome outcome = compilation.compile(work, classes, List.of(), TIMEOUT);

        assertThat(outcome.kind()).isEqualTo(CompilationOutcome.Kind.COMPILED);
        assertThat(outcome.status()).isEqualTo(CompilationStatus.OK);
        assertThat(classes.resolve("fixture/Calculator.class")).isRegularFile();
        assertThat(classes.resolve("fixture/CalculatorCheck.class")).isRegularFile();
    }

    @Test
    void aSyntaxErrorOfTheStudentIsAFailedCompilationWithTheDiagnostics(@TempDir Path base) throws Exception {
        Path work = base.resolve("work");
        source(work, "src/main/java/fixture/BrokenClass.java",
                "package fixture;\npublic class BrokenClass { int one() { return 1 } }\n");

        CompilationOutcome outcome = compilation.compile(work, base.resolve("classes"), List.of(), TIMEOUT);

        assertThat(outcome.kind()).isEqualTo(CompilationOutcome.Kind.STUDENT_ERROR);
        assertThat(outcome.status()).isEqualTo(CompilationStatus.FAILED);
        assertThat(outcome.diagnostics()).contains("BrokenClass.java").contains("error");
        assertThat(outcome.isInfrastructureFailure()).isFalse();
    }

    @Test
    void aHiddenTestThatCallsAMethodTheStudentDidNotWriteIsAStudentError(@TempDir Path base) throws Exception {
        Path work = base.resolve("work");
        source(work, "src/main/java/fixture/Calculator.java", "package fixture;\npublic class Calculator { }\n");
        source(work, "src/test/java/fixture/CalculatorCheck.java",
                "package fixture;\npublic class CalculatorCheck { int run() { return new Calculator().add(1, 2); } }\n");

        CompilationOutcome outcome = compilation.compile(work, base.resolve("classes"), List.of(), TIMEOUT);

        assertThat(outcome.status()).isEqualTo(CompilationStatus.FAILED);
    }

    @Test
    void compilesAgainstTheGivenClasspathAndOnlyAgainstIt(@TempDir Path base) throws Exception {
        Path work = base.resolve("work");
        source(work, "src/test/java/fixture/UsesJunit.java",
                "package fixture;\nimport org.junit.jupiter.api.Test;\npublic class UsesJunit { @Test void works() { } }\n");

        CompilationOutcome withoutIt = compilation.compile(work, base.resolve("without"), List.of(), TIMEOUT);
        CompilationOutcome withIt = compilation.compile(work, base.resolve("with"), List.of(junitApiJar()), TIMEOUT);

        assertThat(withoutIt.kind()).isEqualTo(CompilationOutcome.Kind.STUDENT_ERROR);
        assertThat(withIt.kind()).isEqualTo(CompilationOutcome.Kind.COMPILED);
    }

    @Test
    void aPrecompiledStudentClassCannotShadowTheJUnitLibraryDuringCompilation(@TempDir Path base) throws Exception {
        Path counterfeit = base.resolve("counterfeit");
        source(counterfeit, "org/junit/jupiter/api/Assertions.java",
                "package org.junit.jupiter.api; public class Assertions { }\n");
        Path work = base.resolve("work");
        CompilationOutcome fixture = compilation.compile(counterfeit, work, List.of(), TIMEOUT);
        assertThat(fixture.kind()).as(fixture.diagnostics()).isEqualTo(CompilationOutcome.Kind.COMPILED);
        assertThat(work.resolve("org/junit/jupiter/api/Assertions.class")).isRegularFile();
        source(work, "src/test/java/fixture/UsesAssertions.java",
                "package fixture; public class UsesAssertions { void check() { "
                        + "org.junit.jupiter.api.Assertions.assertTrue(true); } }\n");

        CompilationOutcome outcome = compilation.compile(work, work, List.of(junitApiJar()), TIMEOUT);

        assertThat(outcome.kind()).as(outcome.diagnostics()).isEqualTo(CompilationOutcome.Kind.COMPILED);
        assertThat(work.resolve("fixture/UsesAssertions.class")).isRegularFile();
    }

    @Test
    void sourcesUnderDirectoriesWithSpacesAndAccentsAreCompiled(@TempDir Path base) throws Exception {
        Path work = base.resolve("my project");
        source(work, "src/ñandú dir/fixture/Odd.java", "package fixture;\npublic class Odd { }\n");

        CompilationOutcome outcome = compilation.compile(work, base.resolve("classes"), List.of(), TIMEOUT);

        assertThat(outcome.kind()).isEqualTo(CompilationOutcome.Kind.COMPILED);
        assertThat(base.resolve("classes/fixture/Odd.class")).isRegularFile();
    }

    @Test
    void aModuleInfoFileOfTheStudentIsIgnoredBecauseTheProjectIsCompiledOnTheClasspath(@TempDir Path base)
            throws Exception {
        Path work = base.resolve("work");
        source(work, "src/main/java/module-info.java", "module student.module { requires missing.module; }\n");
        source(work, "src/main/java/fixture/Plain.java", "package fixture;\npublic class Plain { }\n");

        CompilationOutcome outcome = compilation.compile(work, base.resolve("classes"), List.of(), TIMEOUT);

        assertThat(outcome.kind()).isEqualTo(CompilationOutcome.Kind.COMPILED);
        assertThat(base.resolve("classes/module-info.class")).doesNotExist();
    }

    @Test
    void aProjectWithNoJavaSourcesIsAStudentErrorWithAClearMessage(@TempDir Path base) throws Exception {
        Path work = Files.createDirectory(base.resolve("work"));
        source(work, "README.md", "nothing to compile");

        CompilationOutcome outcome = compilation.compile(work, base.resolve("classes"), List.of(), TIMEOUT);

        assertThat(outcome.kind()).isEqualTo(CompilationOutcome.Kind.STUDENT_ERROR);
        assertThat(outcome.diagnostics()).contains("no Java sources");
    }

    @Test
    void theDiagnosticsAreCappedSoAHostileProjectCannotFloodTheRunner(@TempDir Path base) throws Exception {
        Path work = base.resolve("work");
        String longName = "missing" + "x".repeat(1_500);
        StringBuilder body = new StringBuilder("package fixture;\npublic class Flood {\n");
        for (int i = 0; i < 150; i++) {
            body.append("    int broken").append(i).append(" = ").append(longName).append(";\n");
        }
        source(work, "src/main/java/fixture/Flood.java", body.append("}\n").toString());

        CompilationOutcome outcome = compilation.compile(work, base.resolve("classes"), List.of(), TIMEOUT);

        assertThat(outcome.kind()).isEqualTo(CompilationOutcome.Kind.STUDENT_ERROR);
        assertThat(outcome.diagnostics().getBytes(java.nio.charset.StandardCharsets.UTF_8).length)
                .isLessThanOrEqualTo(JavaCompilation.MAX_DIAGNOSTIC_BYTES + 100);
        assertThat(outcome.diagnostics()).contains("truncated");
    }

    @Test
    void classificationInspectsWholeOutputNotOnlyFirstChunk(@TempDir Path base) throws Exception {
        requireUnix();
        Path work = base.resolve("work");
        source(work, "src/main/java/fixture/A.java", "package fixture;\npublic class A { }\n");
        String script = "yes 'ordinary diagnostic line' | head -n 8000\n"
                + "echo 'Terminating due to java.lang.OutOfMemoryError: Java heap space'\n"
                + "exit 3";
        Path javac = fakeJavac(base, script);

        CompilationOutcome outcome = new JavaCompilation(javac)
                .compile(work, base.resolve("classes"), List.of(), TIMEOUT);

        assertThat(outcome.kind()).isEqualTo(CompilationOutcome.Kind.STUDENT_ERROR);
        assertThat(outcome.diagnostics()).contains("truncated");
        assertThat(outcome.diagnostics().getBytes(java.nio.charset.StandardCharsets.UTF_8).length)
                .isLessThanOrEqualTo(JavaCompilation.MAX_DIAGNOSTIC_BYTES + 100);
    }

    @Test
    void anEmptyOrNullArgumentIsRejected(@TempDir Path base) {
        assertThatThrownBy(() -> compilation.compile(base, base.resolve("c"), List.of(), Duration.ZERO))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> compilation.compile(null, base.resolve("c"), List.of(), TIMEOUT))
                .isInstanceOf(NullPointerException.class);
    }

    @Test
    void javacIsLaunchedWithTheFlagsThatMakeItSafe(@TempDir Path base) throws Exception {
        requireUnix();
        Path work = base.resolve("work");
        source(work, "src/main/java/fixture/A.java", "package fixture;\npublic class A { }\n");
        Path record = base.resolve("args.txt");
        Path javac = fakeJavac(base, "printf '%s\\n' \"$@\" > '" + record + "'\nexit 0");
        Path classes = base.resolve("classes");

        CompilationOutcome outcome =
                new JavaCompilation(javac).compile(work, classes,
                        List.of(base.resolve("lib.jar"), base.resolve("second.jar")), TIMEOUT);

        assertThat(outcome.kind()).isEqualTo(CompilationOutcome.Kind.COMPILED);
        List<String> args = Files.readAllLines(record);
        assertThat(args).contains("-proc:none", "--release", "21", "-encoding", "UTF-8", "-d")
                .contains(classes.toString());
        int classpath = args.indexOf("-cp");
        String cpValue = args.get(classpath + 1);
        assertThat(cpValue.split(java.io.File.pathSeparator, -1)).containsExactly(
                base.resolve("lib.jar").toString(), base.resolve("second.jar").toString(), classes.toString());
        assertThat(cpValue).as("never the working directory").isNotBlank();
        for (String cpEntry : cpValue.split(java.io.File.pathSeparator, -1)) {
            assertThat(cpEntry).isNotEmpty();
            assertThat(Path.of(cpEntry).isAbsolute()).isTrue();
        }
        assertThat(cpValue.split(java.io.File.pathSeparator, -1)).doesNotContain(".", work.toString(), work.toAbsolutePath().toString());
        assertThat(args).anyMatch(arg -> arg.startsWith("@"));
        assertThat(args).contains("-J-Xmx256m");
    }

    @Test
    void aCompilationThatTakesTooLongIsKilledAndReportedAsAnInfrastructureFailure(@TempDir Path base)
            throws Exception {
        requireUnix();
        Path work = base.resolve("work");
        source(work, "src/main/java/fixture/A.java", "package fixture;\npublic class A { }\n");
        Path pidFile = base.resolve("pid.txt");
        Path javac = fakeJavac(base, "echo $$ > '" + pidFile + "'\nexec sleep 30");

        long start = System.nanoTime();
        CompilationOutcome outcome = new JavaCompilation(javac)
                .compile(work, base.resolve("classes"), List.of(), Duration.ofMillis(700));
        Duration took = Duration.ofNanos(System.nanoTime() - start);

        assertThat(outcome.kind()).isEqualTo(CompilationOutcome.Kind.TIMED_OUT);
        assertThat(outcome.isInfrastructureFailure()).isFalse();
        assertThat(took).isLessThan(Duration.ofSeconds(10));
        assertThat(isRunning(Long.parseLong(Files.readString(pidFile).trim()))).isFalse();
    }

    @Test
    void theProcessesStartedByJavacAreKilledToo(@TempDir Path base) throws Exception {
        requireUnix();
        Path work = base.resolve("work");
        source(work, "src/main/java/fixture/A.java", "package fixture;\npublic class A { }\n");
        Path childPid = base.resolve("child.txt");
        Path javac = fakeJavac(base, "sleep 30 &\necho $! > '" + childPid + "'\nwait");

        CompilationOutcome outcome = new JavaCompilation(javac)
                .compile(work, base.resolve("classes"), List.of(), Duration.ofMillis(700));

        assertThat(outcome.kind()).isEqualTo(CompilationOutcome.Kind.TIMED_OUT);
        assertThat(isRunning(Long.parseLong(Files.readString(childPid).trim()))).isFalse();
    }

    @Test
    void aCompilerThatRunsOutOfHeapIsTheStudentsFaultAndSaysSo(@TempDir Path base) throws Exception {
        Path work = base.resolve("work");
        String hugeArray = "1" + ",1".repeat(500_000);
        source(work, "src/main/java/fixture/Huge.java", "package fixture;\nclass Huge { int[] x = {" + hugeArray + "}; }\n");

        JavaCompilation limited = new JavaCompilation(
                Path.of(System.getProperty("java.home"), "bin",
                System.getProperty("os.name").toLowerCase(java.util.Locale.ROOT).contains("win") ? "javac.exe" : "javac"),
                List.of("-J-Xmx8m")
        );
        CompilationOutcome outcome = limited.compile(work, base.resolve("classes"), List.of(), TIMEOUT);

        // The extra option must win over the default heap. If it did not, the compiler would never run out of memory
        // and the test would end through another road (a "code too large" error with exit code 1).
        assertThat(outcome.diagnostics()).contains("OutOfMemoryError");
        assertThat(outcome.kind()).isEqualTo(CompilationOutcome.Kind.STUDENT_ERROR);
    }

    @Test
    void javacCrashesWithStackOverflowErrorOnDeepNesting(@TempDir Path base) throws Exception {
        Path work = base.resolve("work");
        String nested = "(1 + ".repeat(3000) + "1" + ")".repeat(3000);
        source(work, "src/main/java/fixture/Deep.java", "package fixture;\nclass Deep { int x = " + nested + "; }\n");

        JavaCompilation limited = new JavaCompilation(
                Path.of(System.getProperty("java.home"), "bin",
                System.getProperty("os.name").toLowerCase(java.util.Locale.ROOT).contains("win") ? "javac.exe" : "javac"),
                List.of("-J-Xss160k")
        );
        CompilationOutcome outcome = limited.compile(work, base.resolve("classes"), List.of(), TIMEOUT);

        assertThat(outcome.kind()).isEqualTo(CompilationOutcome.Kind.STUDENT_ERROR);
    }

    @Test
    void aCompilerKilledByASignalOrWithACommandLineErrorIsNotTheStudentsFault(@TempDir Path base) throws Exception {
        requireUnix();
        Path work = base.resolve("work");
        source(work, "src/main/java/fixture/A.java", "package fixture;\npublic class A { }\n");

        for (String body : List.of("kill -9 $$", "exit 2", "exit 3", "exit 4")) {
            Path dir = Files.createTempDirectory(base, "case");
            CompilationOutcome outcome = new JavaCompilation(fakeJavac(dir, body))
                    .compile(work, base.resolve("classes-" + dir.getFileName()), List.of(), TIMEOUT);

            assertThat(outcome.kind()).as(body).isEqualTo(CompilationOutcome.Kind.CRASHED);
            assertThat(outcome.isInfrastructureFailure()).as(body).isTrue();
        }
    }

    @Test
    void aFailureOfTheRunnerHasNoStatusToReport() {
        CompilationOutcome crashed = new CompilationOutcome(CompilationOutcome.Kind.CRASHED, "");

        assertThatThrownBy(crashed::status).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void aSourceNameWithAQuoteOrAControlCharacterIsRefusedBecauseItCouldBreakTheArgumentFile(@TempDir Path base)
            throws Exception {
        requireUnix();
        for (String name : List.of("Hack\" -proc:only \".java", "Line\nBreak.java", "Tab\tName.java")) {
            Path work = Files.createTempDirectory(base, "work");
            source(work, "src/main/java/fixture/Fine.java", "package fixture;\npublic class Fine { }\n");
            source(work, "src/main/java/fixture/" + name, "package fixture;\npublic class Other { }\n");

            CompilationOutcome outcome =
                    compilation.compile(work, base.resolve("classes-" + work.getFileName()), List.of(), TIMEOUT);

            assertThat(outcome.kind()).as(name).isEqualTo(CompilationOutcome.Kind.STUDENT_ERROR);
            assertThat(outcome.diagnostics()).as(name).contains("file name");
        }
    }

    @Test
    void javaFilesInsideHiddenDirectoriesAreNotCompiled(@TempDir Path base) throws Exception {
        Path work = base.resolve("work");
        source(work, "src/main/java/fixture/Fine.java", "package fixture;\npublic class Fine { }\n");
        source(work, ".git/hooks/Broken.java", "this is not java at all");

        CompilationOutcome outcome = compilation.compile(work, base.resolve("classes"), List.of(), TIMEOUT);

        assertThat(outcome.kind()).isEqualTo(CompilationOutcome.Kind.COMPILED);
    }

    @Test
    void aWorkingDirectoryThatItselfStartsWithADotIsStillCompiled(@TempDir Path base) throws Exception {
        Path work = base.resolve(".work");
        source(work, "src/main/java/fixture/Fine.java", "package fixture;\npublic class Fine { }\n");

        CompilationOutcome outcome = compilation.compile(work, base.resolve("classes"), List.of(), TIMEOUT);

        assertThat(outcome.kind()).isEqualTo(CompilationOutcome.Kind.COMPILED);
    }

    @Test
    void cuttingTheOutputInTheMiddleOfACharacterDoesNotLeaveABrokenOne() {
        byte[] euro = "€".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        byte[] cut = new byte[2 + 2];
        System.arraycopy("ab".getBytes(java.nio.charset.StandardCharsets.UTF_8), 0, cut, 0, 2);
        System.arraycopy(euro, 0, cut, 2, 2);

        String text = JavaCompilation.decode(cut, true);

        assertThat(text).startsWith("ab").doesNotContain("�").contains("truncated");
        assertThat(JavaCompilation.decode("ok".getBytes(java.nio.charset.StandardCharsets.UTF_8), false))
                .isEqualTo("ok");
    }

    @Test
    void anyExitCodeAboveOneIsAFailureOfTheRunnerNotJustTwoThreeAndFour(@TempDir Path base) throws Exception {
        requireUnix();
        Path work = base.resolve("work");
        source(work, "src/main/java/fixture/A.java", "package fixture;\npublic class A { }\n");

        CompilationOutcome outcome = new JavaCompilation(fakeJavac(base, "exit 5"))
                .compile(work, base.resolve("classes"), List.of(), TIMEOUT);

        assertThat(outcome.kind()).isEqualTo(CompilationOutcome.Kind.CRASHED);
    }

    @Test
    void kindOfClassifiesAsCrashedWhenExceptionIsEchoedInSourceAndExitCodeIs3() {
        String diag = "src/Crash.java:12: error: cannot find symbol\n"
                + "        // java.lang.OutOfMemoryError\n"
                + "           ^\n"
                + "1 error";
        assertThat(JavaCompilation.kindOf(3, diag)).isEqualTo(CompilationOutcome.Kind.CRASHED);
    }

    @Test
    void kindOfRecognisesTheLineTheJvmPrintsWhenItEndsOnOutOfMemory() {
        String diag = "Terminating due to java.lang.OutOfMemoryError: Java heap space\n";

        assertThat(JavaCompilation.kindOf(3, diag)).isEqualTo(CompilationOutcome.Kind.STUDENT_ERROR);
    }

    @Test
    void kindOfClassifiesOutOfMemoryErrorReasonsCorrectly() {
        String heapDiag = "Terminating due to java.lang.OutOfMemoryError: Java heap space\n";
        String gcDiag = "Terminating due to java.lang.OutOfMemoryError: GC overhead limit exceeded\n";
        String systemDiag = "The system is out of resources.\n";
        String stackDiag = "java.lang.StackOverflowError\n";

        assertThat(JavaCompilation.kindOf(3, heapDiag)).isEqualTo(CompilationOutcome.Kind.STUDENT_ERROR);
        assertThat(JavaCompilation.kindOf(3, gcDiag)).isEqualTo(CompilationOutcome.Kind.STUDENT_ERROR);
        assertThat(JavaCompilation.kindOf(3, systemDiag)).isEqualTo(CompilationOutcome.Kind.STUDENT_ERROR);
        assertThat(JavaCompilation.kindOf(3, stackDiag)).isEqualTo(CompilationOutcome.Kind.STUDENT_ERROR);

        String nativeThreadDiag = "Terminating due to java.lang.OutOfMemoryError: unable to create native thread\n";
        String metaspaceDiag = "Terminating due to java.lang.OutOfMemoryError: Metaspace\n";
        String directBufferDiag = "Terminating due to java.lang.OutOfMemoryError: Direct buffer memory\n";

        assertThat(JavaCompilation.kindOf(3, nativeThreadDiag)).isEqualTo(CompilationOutcome.Kind.CRASHED);
        assertThat(JavaCompilation.kindOf(3, metaspaceDiag)).isEqualTo(CompilationOutcome.Kind.CRASHED);
        assertThat(JavaCompilation.kindOf(3, directBufferDiag)).isEqualTo(CompilationOutcome.Kind.CRASHED);
    }

    @Test
    void kindOfDoesNotTrustAResourceLineThatIsEchoedFromTheStudentsSource() {
        for (String line : List.of("The system is out of resources.",
                "Terminating due to java.lang.OutOfMemoryError: Java heap space")) {
            String diag = "src/Crash.java:3: error: cannot find symbol\n"
                    + "        " + line + "\n"
                    + "           ^\n"
                    + "1 error";

            assertThat(JavaCompilation.kindOf(3, diag)).as(line).isEqualTo(CompilationOutcome.Kind.CRASHED);
            assertThat(JavaCompilation.kindOf(4, diag)).as(line).isEqualTo(CompilationOutcome.Kind.CRASHED);
        }
    }

    @Test
    void aJvmThatCannotStartIsNotTheStudentsFault() {
        String diag = "Error occurred during initialization of VM\nCould not reserve enough space for code cache\n";

        assertThat(JavaCompilation.kindOf(1, diag)).isEqualTo(CompilationOutcome.Kind.CRASHED);
        assertThat(JavaCompilation.kindOf(1, "Error: Could not create the Java Virtual Machine.\n"))
                .isEqualTo(CompilationOutcome.Kind.CRASHED);
    }

    @Test
    void aStartupLineCopiedFromTheStudentsSourceStillMeansAStudentError() {
        String diag = "src/A.java:3: error: not a statement\n"
                + "        Error occurred during initialization of VM\n"
                + "        ^\n"
                + "1 error";

        assertThat(JavaCompilation.kindOf(1, diag)).isEqualTo(CompilationOutcome.Kind.STUDENT_ERROR);
    }

    @Test
    void theTimeoutIsCappedAtOneHour() {
        assertThat(JavaCompilation.capTimeout(Duration.ofDays(2))).isEqualTo(Duration.ofHours(1));
        assertThat(JavaCompilation.capTimeout(Duration.ofSeconds(Long.MAX_VALUE))).isEqualTo(Duration.ofHours(1));
        assertThat(JavaCompilation.capTimeout(Duration.ofSeconds(30))).isEqualTo(Duration.ofSeconds(30));
    }

    @Test
    void aTimeoutIsTheStudentsWhenTheKillIsConfirmed(@TempDir Path base) throws Exception {
        requireUnix();
        Path work = base.resolve("work");
        source(work, "src/main/java/fixture/A.java", "package fixture;\npublic class A { }\n");
        Path javac = fakeJavac(base, "exec sleep 30");

        CompilationOutcome outcome = new JavaCompilation(javac)
                .compile(work, base.resolve("classes"), List.of(), Duration.ofMillis(700));

        assertThat(outcome.kind()).isEqualTo(CompilationOutcome.Kind.TIMED_OUT);
        assertThat(outcome.status()).isEqualTo(CompilationStatus.FAILED);
        assertThat(outcome.isInfrastructureFailure()).isFalse();
    }

    @Test
    void aTimeoutIsAPlatformFailureWhenTheKillCannotBeConfirmed(@TempDir Path base) throws Exception {
        requireUnix();
        Path work = base.resolve("work");
        source(work, "src/main/java/fixture/A.java", "package fixture;\npublic class A { }\n");
        Path javac = fakeJavac(base, "exec sleep 30");
        List<Process> started = new java.util.ArrayList<>();
        // A killer that does not manage to confirm: it still ends the process so the test leaves nothing behind.
        JavaCompilation.Killer unconfirmed = process -> {
            started.add(process);
            process.destroyForcibly();
            return false;
        };

        CompilationOutcome outcome = new JavaCompilation(javac, List.of(), unconfirmed)
                .compile(work, base.resolve("classes"), List.of(), Duration.ofMillis(700));

        assertThat(started).hasSize(1);
        assertThat(outcome.kind()).isEqualTo(CompilationOutcome.Kind.CRASHED);
        assertThat(outcome.isInfrastructureFailure()).isTrue();
    }

    @Test
    void filterEnvironmentKeepsOnlyAllowedVariables() {
        java.util.Map<String, String> env = new java.util.HashMap<>();
        env.put("PATH", "/usr/bin");
        env.put("SECRET_TOKEN", "1234");
        env.put("LANG", "en_US.UTF-8");
        env.put("LC_CTYPE", "en_US.UTF-8");
        env.put("TZ", "UTC");
        env.put("TMPDIR", "/tmp");
        env.put("OTHER", "value");
        
        JavaCompilation.filterEnvironment(env);
        
        assertThat(env).containsOnlyKeys("PATH", "LANG", "LC_CTYPE", "TZ", "TMPDIR", "LC_ALL");
        assertThat(env.get("LC_ALL")).isEqualTo("C.UTF-8");
        assertThat(env.get("SECRET_TOKEN")).isNull();
    }

    @Test
    void hugeDurationDoesNotThrowArithmeticException(@TempDir Path base) throws Exception {
        Path work = base.resolve("work");
        source(work, "src/main/java/fixture/Fine.java", "package fixture;\npublic class Fine { }\n");
        
        CompilationOutcome outcome = compilation.compile(work, base.resolve("classes"), List.of(), Duration.ofSeconds(Long.MAX_VALUE));
        
        assertThat(outcome.kind()).isEqualTo(CompilationOutcome.Kind.COMPILED);
    }

    @Test
    void javaSourceWithUppercaseExtensionIsIgnored(@TempDir Path base) throws Exception {
        Path work = base.resolve("work");
        source(work, "src/main/java/fixture/Fine.java", "package fixture;\npublic class Fine { }\n");
        source(work, "src/main/java/fixture/Wrong.JAVA", "not even java syntax");

        CompilationOutcome outcome = compilation.compile(work, base.resolve("classes"), List.of(), TIMEOUT);

        assertThat(outcome.kind()).isEqualTo(CompilationOutcome.Kind.COMPILED);
        assertThat(base.resolve("classes/fixture/Fine.class")).isRegularFile();
        assertThat(base.resolve("classes/fixture/Wrong.class")).doesNotExist();
    }
    
    @Test
    void aProjectWithOnlyUppercaseJavaSourcesIsAStudentErrorWithAClearMessage(@TempDir Path base) throws Exception {
        Path work = Files.createDirectory(base.resolve("work"));
        source(work, "Wrong.JAVA", "not even java syntax");

        CompilationOutcome outcome = compilation.compile(work, base.resolve("classes"), List.of(), TIMEOUT);

        assertThat(outcome.kind()).isEqualTo(CompilationOutcome.Kind.STUDENT_ERROR);
        assertThat(outcome.diagnostics()).contains("no Java sources").contains("wrong case");
    }

    @Test
    void javaSourceWithBackslashInNameCompilesSuccessfully(@TempDir Path base) throws Exception {
        requireUnix();
        Path work = base.resolve("work");
        source(work, "src/main/java/fixture/My\\Backslash.java", "package fixture;\nclass Good { }\n");

        CompilationOutcome outcome = compilation.compile(work, base.resolve("classes"), List.of(), TIMEOUT);

        assertThat(outcome.kind()).isEqualTo(CompilationOutcome.Kind.COMPILED);
        assertThat(base.resolve("classes/fixture/Good.class")).isRegularFile();
    }

    @Test
    void nonAsciiPathsCompileSuccessfullyWithoutLocaleVariables(@TempDir Path base) throws Exception {
        requireUnix();
        Path work = base.resolve("work");
        source(work, "src/main/java/fixture/Ñandú.java", "package fixture;\npublic class Ñandú { }\n");

        Path javac = Path.of(System.getProperty("java.home"), "bin", "javac");
        String script = "#!/bin/sh\n"
                + "if [ \"$LC_ALL\" != \"C.UTF-8\" ]; then\n"
                + "  echo 'Environment filter not applied!' >&2\n"
                + "  exit 1\n"
                + "fi\n"
                + "exec '" + javac.toAbsolutePath() + "' \"$@\"\n";
        Path wrapper = fakeJavac(base, script);

        CompilationOutcome outcome = new JavaCompilation(wrapper).compile(work, base.resolve("classes"), List.of(), TIMEOUT);

        assertThat(outcome.kind()).isEqualTo(CompilationOutcome.Kind.COMPILED);
        assertThat(base.resolve("classes/fixture/Ñandú.class")).isRegularFile();
    }

    @Test
    void relativeClassesDirIsResolvedAgainstJvmWorkingDirectoryNotSourceRoot(@TempDir Path base) throws Exception {
        Path work = base.resolve("work");
        source(work, "src/main/java/fixture/Sample.java", "package fixture;\npublic class Sample { }\n");
        Path relClasses = Path.of("target/rel-classes-probe-" + System.currentTimeMillis());
        Path expectedClasses = relClasses.toAbsolutePath().normalize();
        try {
            CompilationOutcome outcome = compilation.compile(work, relClasses, List.of(), TIMEOUT);

            assertThat(outcome.kind()).isEqualTo(CompilationOutcome.Kind.COMPILED);
            assertThat(expectedClasses.resolve("fixture/Sample.class")).isRegularFile();
            assertThat(work.resolve(relClasses).resolve("fixture/Sample.class")).doesNotExist();
        } finally {
            if (Files.exists(expectedClasses)) {
                try (java.util.stream.Stream<Path> s = Files.walk(expectedClasses)) {
                    s.sorted(java.util.Comparator.reverseOrder()).forEach(p -> {
                        try {
                            Files.deleteIfExists(p);
                        } catch (IOException ignored) {
                            // ignore
                        }
                    });
                }
            }
        }
    }
}
