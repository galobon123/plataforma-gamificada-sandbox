package ar.edu.utn.frc.tup.p4.runner;

import ar.edu.utn.frc.tup.p4.runner.compile.CompilationOutcome;
import ar.edu.utn.frc.tup.p4.runner.compile.JavaCompilation;
import ar.edu.utn.frc.tup.p4.runner.limits.CgroupLimits;
import ar.edu.utn.frc.tup.p4.runner.limits.LimitVerificationResult;
import ar.edu.utn.frc.tup.p4.runner.limits.LimitVerifier;
import ar.edu.utn.frc.tup.p4.runner.output.OutputDirectory;
import ar.edu.utn.frc.tup.p4.runner.result.CompilationStatus;
import ar.edu.utn.frc.tup.p4.runner.result.Invocation;
import ar.edu.utn.frc.tup.p4.runner.result.ResultsJsonWriter;
import ar.edu.utn.frc.tup.p4.runner.result.RunnerResults;
import ar.edu.utn.frc.tup.p4.runner.result.SuiteResult;
import ar.edu.utn.frc.tup.p4.runner.result.SuiteStatus;
import ar.edu.utn.frc.tup.p4.runner.suite.SuiteRun;
import ar.edu.utn.frc.tup.p4.runner.suite.SuiteRunner;
import ar.edu.utn.frc.tup.p4.runner.suites.InvalidSuitesException;
import ar.edu.utn.frc.tup.p4.runner.suites.SuitesFile;
import ar.edu.utn.frc.tup.p4.runner.suites.SuitesSpec;
import ar.edu.utn.frc.tup.p4.runner.suites.SuiteSpec;
import ar.edu.utn.frc.tup.p4.runner.workspace.OversizedProjectException;
import ar.edu.utn.frc.tup.p4.runner.workspace.TarExtractor;
import ar.edu.utn.frc.tup.p4.runner.workspace.TarLimits;
import ar.edu.utn.frc.tup.p4.runner.workspace.UnsafeArchiveException;
import ar.edu.utn.frc.tup.p4.runner.workspace.Workspace;
import ar.edu.utn.frc.tup.p4.runner.workspace.WorkspaceAssembler;

import ar.edu.utn.frc.tup.p4.runner.suites.Untrusted;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

/**
 * Entry point of the runner.
 */
@SuppressWarnings("PMD.CommentSize")
public final class RunnerMain {

    /** Most characters of compiler diagnostics printed to stderr, well under the 64 KiB of evidence the agent keeps. */
    static final int MAX_DIAGNOSTIC_CHARS = 16 * 1024;

    private RunnerMain() {
    }

    /**
     * Main method.
     *
     * @param args the command line arguments
     */
    public static void main(String[] args) {
        System.exit(run(args, System.in, System.err));
    }

    /**
     * Executes the runner.
     *
     * @param args   command-line arguments
     * @param stdin  standard input for the hidden tests tar
     * @param stderr standard error for error messages
     * @return the exit code
     */
    @SuppressWarnings("PMD.AvoidCatchingGenericException")
    public static int run(String[] args, InputStream stdin, PrintStream stderr) {
        return run(args, stdin, stderr, SuiteRunner::run, CgroupLimits.defaultRoot());
    }

    /** Runs one suite; a seam so tests can replace the real runner with one that fails. */
    @FunctionalInterface
    interface SuiteRunnerFn {

        /**
         * Runs a suite.
         *
         * @param suite     what to run, with the time it may take
         * @param workDir   the work directory
         * @param classpath the classpath of the suite JVM
         * @param heapMb    maximum heap of the suite JVM, in MiB
         * @return the result of the suite
         */
        SuiteRun run(SuiteSpec suite, Path workDir, String classpath, int heapMb);
    }

    /**
     * What the suites produced, in order.
     *
     * @param suites                 the result of every suite
     * @param invocations            the invocations of all of them
     * @param infrastructureFailure  whether any suite hit a platform exception
     */
    private record Ran(List<SuiteResult> suites, List<Invocation> invocations, boolean infrastructureFailure) {
    }

    @SuppressWarnings({"PMD.AvoidCatchingGenericException", "PMD.CognitiveComplexity"})
    static int run(String[] args, InputStream stdin, PrintStream stderr, SuiteRunnerFn suiteRunner,
            CgroupLimits cgroupLimits) {
        return run(args, stdin, stderr, suiteRunner, cgroupLimits, System.getenv());
    }

    @SuppressWarnings({"PMD.AvoidCatchingGenericException", "PMD.CognitiveComplexity"})
    static int run(String[] args, InputStream stdin, PrintStream stderr, SuiteRunnerFn suiteRunner,
            CgroupLimits cgroupLimits, Map<String, String> env) {
        RunnerConfig config;
        try {
            config = RunnerConfig.parse(args, env, message -> stderr.println(Untrusted.quote(message)));
        } catch (IllegalArgumentException e) {
            stderr.println("Usage error: " + Untrusted.quote(e.getMessage()));
            return 2;
        }

        try {
            if (!verifyExpectedLimits(config, cgroupLimits, stderr)) {
                return 1;
            }

            try {
                OutputDirectory.prepareEmpty(config.outputBase(), config.outputDir());
            } catch (IllegalArgumentException e) {
                stderr.println(Untrusted.quote(e.getMessage()));
                return 2;
            } catch (Exception e) {
                stderr.println("Failed to prepare output directory: " + Untrusted.quote(e.getMessage()));
                return 1;
            }

            SuitesSpec suitesSpec;
            try {
                suitesSpec = SuitesFile.read(config.suitesFile());
            } catch (InvalidSuitesException e) {
                stderr.println(Untrusted.quote(e.getMessage()));
                return 2;
            } catch (Exception e) {
                stderr.println("Failed to read suites: " + Untrusted.quote(e.getMessage()));
                return 1;
            }

            Workspace workspace;
            try {
                WorkspaceAssembler assembler = new WorkspaceAssembler(new TarExtractor(TarLimits.supervisorDefaults()));
                workspace = assembler.assemble(config.studentDir(), stdin, config.workDir());
            } catch (UnsafeArchiveException e) {
                stderr.println("Unsafe archive: " + Untrusted.quote(e.getMessage()));
                return 1;
            } catch (OversizedProjectException e) {
                stderr.println("Student project exceeds copy limits: " + Untrusted.quote(e.getMessage()));
                RunnerResults results = new RunnerResults(CompilationStatus.FAILED, "project_too_large", List.of(), List.of());
                new ResultsJsonWriter().write(config.outputDir(), results);
                return 0;
            } catch (Exception e) {
                stderr.println("Workspace assembly failed: " + Untrusted.quote(e.getMessage()));
                return 1;
            }

            List<Path> classpathPaths = Arrays.stream(config.classpath().split(File.pathSeparator))
                    .map(Path::of)
                    .toList();
            JavaCompilation compilation = new JavaCompilation();
            // The compilation timeout was 20 seconds of wall time in the old runner (plan C7).
            final int compilationTimeoutSeconds = 20;
            CompilationOutcome outcome = compilation.compile(
                    config.workDir(), config.workDir(), classpathPaths, Duration.ofSeconds(compilationTimeoutSeconds));

            if (outcome.isInfrastructureFailure()) {
                stderr.println("Compiler infrastructure failure.");
                return 1;
            }

            if (outcome.status() == CompilationStatus.FAILED) {
                reportCompilationFailure(outcome, config.workDir(), stderr);
                RunnerResults results = new RunnerResults(CompilationStatus.FAILED, outcome.reason(), List.of(), List.of());
                new ResultsJsonWriter().write(config.outputDir(), results);
                return 0;
            }

            workspace.removeHiddenTestSources();

            // The libraries must come first on the classpath so a student class cannot shadow a framework or library class.
            String suiteClasspath = config.classpath() + File.pathSeparator + config.workDir().toAbsolutePath();
            Ran ran = runSuites(suitesSpec, config, suiteClasspath, suiteRunner, stderr);

            if (ran.infrastructureFailure()) {
                deleteResultsJsonQuietly(config.outputDir());
                return 1;
            }

            RunnerResults results = new RunnerResults(CompilationStatus.OK, ran.suites(), ran.invocations());
            new ResultsJsonWriter().write(config.outputDir(), results);
            return 0;

        } catch (Throwable e) { // NOPMD - an Error (for example OutOfMemoryError) must still end with the exit code contract
            stderr.println("Infrastructure failure: " + Untrusted.quote(e.getMessage()));
            deleteResultsJsonQuietly(config.outputDir());
            return 1;
        }
    }

    /**
     * Prints what the compiler said when the compilation failed, so the run evidence (the tail of this stderr)
     * explains the {@code rejected} reason instead of staying empty. results.json does not carry it: the diagnostics
     * can quote the hidden tests, so they stay in the run evidence, which only teachers, admins and authorized
     * services read. The text is capped at {@link #MAX_DIAGNOSTIC_CHARS}, well under the evidence the agent keeps, so
     * the header and the first errors are never pushed out; the workspace path is left out of it.
     *
     * @param outcome the failed compilation
     * @param workDir the workspace the compiler ran in
     * @param stderr  where the diagnostics are printed
     */
    private static void reportCompilationFailure(CompilationOutcome outcome, Path workDir, PrintStream stderr) {
        String workspace = workDir.toAbsolutePath().normalize() + File.separator;
        // The compiler echoes the source of the student and of the tests: Untrusted escapes what could mislead a reader.
        stderr.println("Compilation failed (" + outcome.reason() + "):\n"
                + Untrusted.lines(outcome.diagnostics().replace(workspace, ""), MAX_DIAGNOSTIC_CHARS));
    }

    private static void deleteResultsJsonQuietly(Path outputDir) {
        try {
            Files.deleteIfExists(outputDir.resolve("results.json"));
        } catch (IOException ignored) {
            // ignore
        }
    }

    private static boolean verifyExpectedLimits(RunnerConfig config, CgroupLimits cgroupLimits, PrintStream stderr) {
        if (!config.expectedLimits().hasAny()) {
            return true;
        }
        Map<String, LimitVerificationResult> results =
                new LimitVerifier().verify(config.expectedLimits(), cgroupLimits);
        for (Map.Entry<String, LimitVerificationResult> entry : results.entrySet()) {
            if (entry.getValue() instanceof LimitVerificationResult.NotApplied notApplied) {
                stderr.println("Limit not applied for " + entry.getKey() + ": " + notApplied.message());
                return false;
            }
            if (entry.getValue() instanceof LimitVerificationResult.Unknown unknown) {
                stderr.println("Limit could not be verified for " + entry.getKey() + ": " + unknown.message());
                return false;
            }
        }
        return true;
    }

    /**
     * Runs the suites one after the other. A suite that fails, loops or ends the JVM does not stop the next ones; when
     * the total budget is over, the remaining suites are not run and are reported as {@code TIMEOUT}. When less than
     * one second of budget remains, the effective timeout is rounded up to one second to grant a minimum execution
     * window; thus, the total budget can be exceeded by at most one second.
     *
     * @param suitesSpec     the suites to run
     * @param config         the configuration of the run
     * @param suiteClasspath the classpath of every suite JVM
     * @param suiteRunner    how a suite is run
     * @param stderr         standard error output stream for logging platform failures
     * @return the results of all the suites
     */
    @SuppressWarnings("PMD.AvoidInstantiatingObjectsInLoops")
    private static Ran runSuites(SuitesSpec suitesSpec, RunnerConfig config, String suiteClasspath,
            SuiteRunnerFn suiteRunner, PrintStream stderr) {
        List<SuiteResult> suiteResults = new ArrayList<>();
        List<Invocation> invocations = new ArrayList<>();
        boolean infrastructureFailure = false;
        final int maxExceptionChars = 200;
        long budgetNanos = Duration.ofSeconds(config.totalTimeoutSeconds()).toNanos();
        long startNanos = System.nanoTime();
        for (SuiteSpec suite : suitesSpec.suites()) {
            Duration remaining = Duration.ofNanos(budgetNanos - (System.nanoTime() - startNanos));
            if (remaining.isNegative() || remaining.isZero()) {
                suiteResults.add(new SuiteResult(suite.id(), SuiteStatus.TIMEOUT, List.of()));
                continue;
            }
            Duration effectiveTimeout = suite.timeout().compareTo(remaining) < 0 ? suite.timeout() : remaining;
            // When less than 1 second remains, round up to 1 second to grant a minimum execution window.
            // This bounds the total budget overshoot to at most 1 second.
            if (effectiveTimeout.toSeconds() == 0) {
                effectiveTimeout = Duration.ofSeconds(1);
            }
            SuiteSpec effectiveSuite = new SuiteSpec(suite.id(), suite.classes(), suite.methods(), effectiveTimeout);
            try {
                SuiteRun run = suiteRunner.run(effectiveSuite, config.workDir(), suiteClasspath, config.suiteHeapMb());
                suiteResults.add(run.result());
                invocations.addAll(run.invocations());
            } catch (RuntimeException e) {
                infrastructureFailure = true;
                String msg = e.getMessage();
                String details = e.getClass().getName() + (msg != null && !msg.isEmpty() ? ": " + msg : "");
                stderr.println(Untrusted.quote(details, maxExceptionChars));
            }
        }
        return new Ran(suiteResults, invocations, infrastructureFailure);
    }
}
