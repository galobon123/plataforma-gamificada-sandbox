package ar.edu.utn.frc.tup.p4.runner;

import ar.edu.utn.frc.tup.p4.runner.limits.ExpectedLimits;

import java.io.File;
import java.io.IOException;
import java.nio.file.Path;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;

/**
 * Configuration for the runner, parsed from command-line arguments.
 *
 * @param studentDir          path to the read-only student project
 * @param suitesFile          path to suites.json
 * @param outputDir           directory where results.json will be written
 * @param outputBase          the only place outputDir may be inside
 * @param workDir             scratch directory for the workspace (must be empty or absent)
 * @param classpath           classpath for compiling and for the suite JVMs
 * @param totalTimeoutSeconds most seconds the suites may take all together (a proposal, see the plan)
 * @param expectedLimits      expected limits to verify against actual cgroup limits
 * @param suiteHeapMb         maximum heap, in MiB, of the JVM that runs each suite
 */
@SuppressWarnings({"PMD.CommentSize", "PMD.CognitiveComplexity", "PMD.AvoidReassigningLoopVariables", "PMD.UseVarargs"})
public record RunnerConfig(
        Path studentDir,
        Path suitesFile,
        Path outputDir,
        Path outputBase,
        Path workDir,
        String classpath,
        int totalTimeoutSeconds,
        ExpectedLimits expectedLimits,
        int suiteHeapMb) {

    /** Seconds the suites may take all together when nothing is said: one hour. */
    public static final int DEFAULT_TOTAL_TIMEOUT_SECONDS = 3600;

    /** Most seconds that may be asked for: one day. */
    public static final int MAX_TOTAL_TIMEOUT_SECONDS = 86400;

    /** Maximum expected memory limit in megabytes. */
    public static final long MAX_EXPECT_MEMORY_MB = 65536L;

    /** Environment variable that gives the heap of the suite JVM; a runner older than this simply never reads it. */
    public static final String SUITE_HEAP_ENV = "SUITE_HEAP_MB";

    /** Heap, in MiB, of the suite JVM when neither {@code --suite-heap-mb} nor the environment say. */
    public static final int DEFAULT_SUITE_HEAP_MB = 256;

    /** Smallest heap, in MiB, that may be asked for the suite JVM. */
    public static final int MIN_SUITE_HEAP_MB = 16;

    /** Largest heap, in MiB, that may be asked for the suite JVM. */
    public static final int MAX_SUITE_HEAP_MB = 65536;

    /** Maximum expected PIDs limit. */
    public static final long MAX_EXPECT_PIDS = 1048576L;

    /** Maximum expected CPUs limit. */
    public static final double MAX_EXPECT_CPUS = 1024.0;

    /** Number of bytes in one kibibyte. */
    private static final long BYTES_PER_KB = 1024L;

    /**
     * Parses the command-line arguments.
     *
     * @param args the command-line arguments
     * @return the configuration
     * @throws IllegalArgumentException if an argument is missing, repeated, or unrecognized
     */
    public static RunnerConfig parse(String[] args) {
        return parse(args, System.getenv(), message -> { });
    }

    /**
     * Parses the command-line arguments and reads the heap of the suite JVM from the environment when
     * {@code --suite-heap-mb} is absent. An invalid environment value is our bug, not the student's, so it falls back
     * to the default and reports a warning instead of failing the run.
     *
     * @param args    the command-line arguments
     * @param env     the environment (injected so tests do not depend on the real one)
     * @param warning receives the warnings
     * @return the configuration
     * @throws IllegalArgumentException if an argument is missing, repeated, or unrecognized
     */
    public static RunnerConfig parse(String[] args, Map<String, String> env, Consumer<String> warning) {
        Path studentDir = null;
        Path suitesFile = null;
        Path outputDir = null;
        Path outputBase = null;
        Path workDir = null;
        String classpath = null;
        int totalTimeoutSeconds = DEFAULT_TOTAL_TIMEOUT_SECONDS;
        int suiteHeapMb = DEFAULT_SUITE_HEAP_MB;
        boolean suiteHeapSeen = false;
        Optional<Long> expectedMemoryBytes = Optional.empty();
        Optional<Long> expectedPids = Optional.empty();
        Optional<Double> expectedCpus = Optional.empty();

        for (int i = 0; i < args.length; i++) {
            switch (args[i]) {
                case "--student":
                    if (studentDir != null) {
                        throw new IllegalArgumentException("Repeated --student");
                    }
                    studentDir = parseNext(args, i, "Missing value for --student");
                    i++;
                    break;
                case "--suites":
                    if (suitesFile != null) {
                        throw new IllegalArgumentException("Repeated --suites");
                    }
                    suitesFile = parseNext(args, i, "Missing value for --suites");
                    i++;
                    break;
                case "--output":
                    if (outputDir != null) {
                        throw new IllegalArgumentException("Repeated --output");
                    }
                    outputDir = parseNext(args, i, "Missing value for --output");
                    i++;
                    break;
                case "--output-base":
                    if (outputBase != null) {
                        throw new IllegalArgumentException("Repeated --output-base");
                    }
                    outputBase = parseNext(args, i, "Missing value for --output-base");
                    i++;
                    break;
                case "--work":
                    if (workDir != null) {
                        throw new IllegalArgumentException("Repeated --work");
                    }
                    workDir = parseNext(args, i, "Missing value for --work");
                    i++;
                    break;
                case "--libs":
                    if (classpath != null) {
                        throw new IllegalArgumentException("Repeated --libs");
                    }
                    classpath = parseNextString(args, i, "Missing value for --libs");
                    i++;
                    break;
                case "--total-timeout-seconds":
                    try {
                        totalTimeoutSeconds = Integer.parseInt(parseNextString(args, i, "Missing value for --total-timeout-seconds"));
                    } catch (NumberFormatException e) {
                        throw new IllegalArgumentException("Invalid integer for --total-timeout-seconds", e);
                    }
                    if (totalTimeoutSeconds < 1 || totalTimeoutSeconds > MAX_TOTAL_TIMEOUT_SECONDS) {
                        throw new IllegalArgumentException("--total-timeout-seconds must be between 1 and " + MAX_TOTAL_TIMEOUT_SECONDS);
                    }
                    i++;
                    break;
                case "--suite-heap-mb":
                    if (suiteHeapSeen) {
                        throw new IllegalArgumentException("Repeated --suite-heap-mb");
                    }
                    try {
                        suiteHeapMb = Integer.parseInt(parseNextString(args, i, "Missing value for --suite-heap-mb"));
                    } catch (NumberFormatException e) {
                        throw new IllegalArgumentException("Invalid integer for --suite-heap-mb", e);
                    }
                    if (suiteHeapMb < MIN_SUITE_HEAP_MB || suiteHeapMb > MAX_SUITE_HEAP_MB) {
                        throw new IllegalArgumentException("--suite-heap-mb must be between " + MIN_SUITE_HEAP_MB
                                + " and " + MAX_SUITE_HEAP_MB);
                    }
                    suiteHeapSeen = true;
                    i++;
                    break;
                case "--expect-memory-mb":
                    if (expectedMemoryBytes.isPresent()) {
                        throw new IllegalArgumentException("Repeated --expect-memory-mb");
                    }
                    try {
                        long mb = Long.parseLong(parseNextString(args, i, "Missing value for --expect-memory-mb"));
                        if (mb < 1 || mb > MAX_EXPECT_MEMORY_MB) {
                            throw new IllegalArgumentException("--expect-memory-mb must be between 1 and " + MAX_EXPECT_MEMORY_MB);
                        }
                        expectedMemoryBytes = Optional.of(mb * BYTES_PER_KB * BYTES_PER_KB);
                    } catch (NumberFormatException e) {
                        throw new IllegalArgumentException("Invalid integer for --expect-memory-mb", e);
                    }
                    i++;
                    break;
                case "--expect-pids":
                    if (expectedPids.isPresent()) {
                        throw new IllegalArgumentException("Repeated --expect-pids");
                    }
                    try {
                        long pids = Long.parseLong(parseNextString(args, i, "Missing value for --expect-pids"));
                        if (pids < 1 || pids > MAX_EXPECT_PIDS) {
                            throw new IllegalArgumentException("--expect-pids must be between 1 and " + MAX_EXPECT_PIDS);
                        }
                        expectedPids = Optional.of(pids);
                    } catch (NumberFormatException e) {
                        throw new IllegalArgumentException("Invalid integer for --expect-pids", e);
                    }
                    i++;
                    break;
                case "--expect-cpus":
                    if (expectedCpus.isPresent()) {
                        throw new IllegalArgumentException("Repeated --expect-cpus");
                    }
                    try {
                        double cpus = Double.parseDouble(parseNextString(args, i, "Missing value for --expect-cpus"));
                        // NaN is not caught by the range check, because every comparison with it is false.
                        if (!Double.isFinite(cpus) || cpus <= 0 || cpus > MAX_EXPECT_CPUS) {
                            throw new IllegalArgumentException("--expect-cpus must be between > 0 and " + MAX_EXPECT_CPUS);
                        }
                        expectedCpus = Optional.of(cpus);
                    } catch (NumberFormatException e) {
                        throw new IllegalArgumentException("Invalid decimal for --expect-cpus", e);
                    }
                    i++;
                    break;
                default:
                    throw new IllegalArgumentException("Unknown argument: " + args[i]);
            }
        }

        if (!suiteHeapSeen) {
            suiteHeapMb = heapFromEnvironment(env, warning);
        }
        validateRequiredArgs(studentDir, suitesFile, outputDir, outputBase, workDir, classpath);
        validatePaths(studentDir, outputDir, workDir);
        validateClasspath(classpath, studentDir, workDir);

        ExpectedLimits expectedLimits = new ExpectedLimits(expectedMemoryBytes, expectedPids, expectedCpus);

        return new RunnerConfig(studentDir, suitesFile, outputDir, outputBase, workDir, classpath,
                totalTimeoutSeconds, expectedLimits, suiteHeapMb);
    }

    private static int heapFromEnvironment(Map<String, String> env, Consumer<String> warning) {
        String raw = env.get(SUITE_HEAP_ENV);
        if (raw == null) {
            return DEFAULT_SUITE_HEAP_MB;
        }
        int mb;
        try {
            mb = Integer.parseInt(raw.trim());
        } catch (NumberFormatException e) {
            mb = -1; // not a number: reported below with the out-of-range values
        }
        if (mb >= MIN_SUITE_HEAP_MB && mb <= MAX_SUITE_HEAP_MB) {
            return mb;
        }
        warning.accept("Ignoring invalid " + SUITE_HEAP_ENV + ", using " + DEFAULT_SUITE_HEAP_MB
                + " (expected an integer between " + MIN_SUITE_HEAP_MB + " and " + MAX_SUITE_HEAP_MB + ")");
        return DEFAULT_SUITE_HEAP_MB;
    }

    private static void validateRequiredArgs(Path studentDir, Path suitesFile, Path outputDir, Path outputBase,
            Path workDir, String classpath) {
        if (studentDir == null) {
            throw new IllegalArgumentException("Missing --student");
        }
        if (suitesFile == null) {
            throw new IllegalArgumentException("Missing --suites");
        }
        if (outputDir == null) {
            throw new IllegalArgumentException("Missing --output");
        }
        if (outputBase == null) {
            throw new IllegalArgumentException("Missing --output-base");
        }
        if (workDir == null) {
            throw new IllegalArgumentException("Missing --work");
        }
        if (classpath == null) {
            throw new IllegalArgumentException("Missing --libs");
        }
    }

    private static void validatePaths(Path studentDir, Path outputDir, Path workDir) {
        Path absStudent = studentDir.toAbsolutePath().normalize();
        Path absOutput = outputDir.toAbsolutePath().normalize();
        Path absWork = workDir.toAbsolutePath().normalize();

        if (absOutput.startsWith(absWork) || absWork.startsWith(absOutput)) {
            throw new IllegalArgumentException("--output and --work cannot overlap");
        }
        if (absOutput.startsWith(absStudent) || absStudent.startsWith(absOutput)) {
            throw new IllegalArgumentException("--output and --student cannot overlap");
        }
        if (absWork.startsWith(absStudent) || absStudent.startsWith(absWork)) {
            throw new IllegalArgumentException("--work and --student cannot overlap");
        }
    }

    private static void validateClasspath(String classpath, Path studentDir, Path workDir) {
        Path absStudent = studentDir.toAbsolutePath().normalize();
        Path absWork = workDir.toAbsolutePath().normalize();

        for (String lib : classpath.split(File.pathSeparator, -1)) {
            if (lib.isEmpty()) {
                throw new IllegalArgumentException("Empty classpath entry");
            }
            Path libPath = Path.of(lib);
            if (!libPath.isAbsolute()) {
                throw new IllegalArgumentException("Classpath entry must be absolute: " + lib);
            }
            Path resolved;
            try {
                resolved = libPath.toRealPath();
            } catch (IOException e) {
                resolved = libPath.toAbsolutePath().normalize();
            }
            if (resolved.startsWith(absStudent) || resolved.startsWith(absWork)) {
                throw new IllegalArgumentException("Classpath entry cannot be inside --student or --work: " + lib);
            }
        }
    }

    private static Path parseNext(String[] args, int index, String error) {
        return Path.of(parseNextString(args, index, error));
    }

    private static String parseNextString(String[] args, int index, String error) {
        if (index + 1 >= args.length) {
            throw new IllegalArgumentException(error);
        }
        String value = args[index + 1];
        if (value.isEmpty()) {
            throw new IllegalArgumentException("Empty value for " + args[index]);
        }
        return value;
    }
}
