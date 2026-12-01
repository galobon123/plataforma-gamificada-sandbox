package ar.edu.utn.frc.tup.p4.runner.compile;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.TimeUnit;

/**
 * Compiles the student's code and the hidden tests once, in one {@code javac} run (HU-4.3-T1).
 *
 * <p>{@code javac} runs as a separate process with a time limit, because a hostile source can make a compiler hang or
 * eat memory and an in-process compiler could not be stopped. It is started with annotation processing off, the
 * classpath written out explicitly (never the working directory) and a bounded heap. When time runs out the compiler
 * and everything it started are killed. The compiler's output is kept up to a limit.
 */
@SuppressWarnings({"PMD.CommentSize", "PMD.GodClass"})
public final class JavaCompilation {

    /** Most bytes of compiler output that are kept. */
    public static final int MAX_DIAGNOSTIC_BYTES = 64 * 1024;

    /** Most bytes read from the end of compiler output for classification. */
    public static final int TAIL_DIAGNOSTIC_BYTES = 8 * 1024;

    /** Longest time the compiler may run, whatever the caller asks for. */
    private static final Duration MAX_TIMEOUT = Duration.ofHours(1);

    /** Java release the sources are compiled for. */
    private static final String RELEASE = "21";

    /** Heap given to the compiler, in MiB. */
    private static final int COMPILER_HEAP_MB = 256;

    /** Exit code of {@code javac} when it rejected the sources. */
    private static final int EXIT_SOURCE_ERRORS = 1;

    /** Exit code of javac when it crashed (system error). */
    private static final int EXIT_SYSTEM_ERROR = 3;

    /** Exit code of javac when it ended abnormally (for example, out of memory). */
    private static final int EXIT_ABNORMAL = 4;

    /** Diagnostic line printed when the system runs out of resources. */
    private static final String SYSTEM_OUT_OF_RESOURCES = "The system is out of resources.";

    /** Diagnostic line prefix for JVM OOM termination. */
    private static final String TERMINATING_OOM_PREFIX = "Terminating due to java.lang.OutOfMemoryError";

    /** Diagnostic string for OutOfMemoryError. */
    private static final String OOM_ERROR = "java.lang.OutOfMemoryError";

    /** Diagnostic string for StackOverflowError. */
    private static final String STACK_OVERFLOW_ERROR = "java.lang.StackOverflowError";

    /** Thread exception diagnostic line prefix. */
    private static final String EXCEPTION_IN_THREAD = "Exception in thread";

    /** Reason suffix for Java heap space OOM. */
    private static final String HEAP_SPACE_SUFFIX = ": Java heap space";

    /** Reason suffix for GC overhead limit exceeded OOM. */
    private static final String GC_OVERHEAD_SUFFIX = ": GC overhead limit exceeded";

    /** The compiler to run. */
    private final Path javac;

    /** Extra options for the JVM. */
    private final List<String> extraJvmOptions;

    /** Kills the compiler and its descendants; {@code true} when they are confirmed gone. */
    private final Killer killer;

    /**
     * Creates a compilation that uses the {@code javac} of the JDK this runner runs on.
     */
    public JavaCompilation() {
        this(Path.of(System.getProperty("java.home"), "bin",
                System.getProperty("os.name").toLowerCase(Locale.ROOT).contains("win") ? "javac.exe" : "javac"));
    }

    /**
     * Creates a compilation that uses a given compiler. The tests use it to stand in a slow or broken one.
     *
     * @param javacExecutable path of the compiler to run
     */
    public JavaCompilation(Path javacExecutable) {
        this(javacExecutable, List.of());
    }

    /**
     * Creates a compilation that uses a given compiler and extra JVM options.
     *
     * @param javacExecutable path of the compiler to run
     * @param extraOptions options for the JVM
     */
    JavaCompilation(Path javacExecutable, List<String> extraOptions) {
        this(javacExecutable, extraOptions, ProcessTree::kill);
    }

    /**
     * Creates a compilation with a given way of killing the compiler; the tests use it to stand in a kill that cannot
     * be confirmed.
     *
     * @param javacExecutable path of the compiler to run
     * @param extraOptions    options for the JVM
     * @param processKiller   kills a process and its descendants; {@code true} when they are confirmed gone
     */
    JavaCompilation(Path javacExecutable, List<String> extraOptions, Killer processKiller) {
        this.javac = Objects.requireNonNull(javacExecutable, "javacExecutable");
        this.extraJvmOptions = List.copyOf(extraOptions);
        this.killer = Objects.requireNonNull(processKiller, "processKiller");
    }

    /** Kills the compiler and what it started; a seam so tests can stand in a kill that cannot be confirmed. */
    @FunctionalInterface
    interface Killer {

        /**
         * Kills a process and its descendants.
         *
         * @param process what to kill
         * @return {@code true} when they are confirmed gone
         * @throws InterruptedException if the wait for them is interrupted
         */
        boolean kill(Process process) throws InterruptedException;
    }

    /**
     * Compiles every Java source under a directory.
     *
     * @param sourceRoot directory with the student's project and the hidden tests laid over it
     * @param classesDir directory the classes are written to; created when missing
     * @param classpath  jars and directories the sources compile against (for example the JUnit libraries)
     * @param timeout    how long the compiler may run; a time longer than one hour is cut to one hour
     * @return how the compilation ended
     * @throws IllegalArgumentException if the timeout is not positive, or a classpath entry is empty or not absolute
     * @throws IOException              if the compiler cannot be started or its files cannot be handled
     * @throws InterruptedException     if the wait for the compiler is interrupted (the compiler is killed first)
     */
    @SuppressWarnings({"PMD.CognitiveComplexity", "PMD.EmptyCatchBlock"})
    public CompilationOutcome compile(Path sourceRoot, Path classesDir, List<Path> classpath, Duration timeout)
            throws IOException, InterruptedException {
        Objects.requireNonNull(sourceRoot, "sourceRoot");
        Objects.requireNonNull(classesDir, "classesDir");
        Objects.requireNonNull(classpath, "classpath");
        Objects.requireNonNull(timeout, "timeout");
        if (timeout.isZero() || timeout.isNegative()) {
            throw new IllegalArgumentException("the timeout must be positive: " + timeout);
        }
        List<Path> sources = SourceFiles.find(sourceRoot);
        if (sources.isEmpty()) {
            boolean hasWrongCase = SourceFiles.hasWrongCaseJavaFiles(sourceRoot);
            if (hasWrongCase) {
                return new CompilationOutcome(CompilationOutcome.Kind.STUDENT_ERROR,
                        "no Java sources found under " + sourceRoot + " (but found files with wrong case like .JAVA)");
            }
            return new CompilationOutcome(CompilationOutcome.Kind.STUDENT_ERROR,
                    "no Java sources found under " + sourceRoot);
        }
        for (Path source : sources) {
            String problem = SourceFiles.unsafeName(source);
            if (problem != null) {
                return new CompilationOutcome(CompilationOutcome.Kind.STUDENT_ERROR, problem);
            }
        }
        for (Path cpEntry : classpath) {
            if (cpEntry.toString().isEmpty()) {
                throw new IllegalArgumentException("empty classpath entry");
            }
            if (!cpEntry.isAbsolute()) {
                throw new IllegalArgumentException("classpath entry not absolute: " + cpEntry);
            }
        }
        Path targetClassesDir = classesDir.toAbsolutePath().normalize();
        Files.createDirectories(targetClassesDir);

        Path argumentFile = null;
        Path output = null;
        try {
            argumentFile = Files.createTempFile("javac-sources-", ".txt");
            output = Files.createTempFile("javac-output-", ".txt");
            SourceFiles.writeArgumentFile(sources, argumentFile);
            return run(command(targetClassesDir, classpath, argumentFile), sourceRoot, output, timeout);
        } finally {
            if (argumentFile != null) {
                try {
                    Files.deleteIfExists(argumentFile);
                } catch (IOException e) {
                    // ignore
                }
            }
            if (output != null) {
                try {
                    Files.deleteIfExists(output);
                } catch (IOException e) {
                    // ignore
                }
            }
        }
    }

    private List<String> command(Path classesDir, List<Path> classpath, Path argumentFile) {
        List<String> entries = new ArrayList<>();
        // Match execution: student classes must not shadow the framework or library classes while compiling.
        classpath.forEach(entry -> entries.add(entry.toString()));
        entries.add(classesDir.toString());
        List<String> cmd = new ArrayList<>();
        cmd.add(javac.toString());
        cmd.addAll(List.of("-J-Xmx" + COMPILER_HEAP_MB + "m", "-J-XX:+ExitOnOutOfMemoryError"));
        // After the defaults, because when the JVM gets an option twice the last one is the one that counts.
        cmd.addAll(extraJvmOptions);
        cmd.addAll(List.of(
                "-proc:none", "--release", RELEASE, "-encoding", "UTF-8", "-Xlint:none",
                "-d", classesDir.toString(),
                "-cp", String.join(File.pathSeparator, entries),
                "@" + argumentFile));
        return cmd;
    }

    /**
     * Applies the longest time the compiler may be given, whatever the caller asks for.
     *
     * @param requested what the caller asked for
     * @return the requested time, or {@link #MAX_TIMEOUT} when it is longer
     */
    static Duration capTimeout(Duration requested) {
        return requested.compareTo(MAX_TIMEOUT) > 0 ? MAX_TIMEOUT : requested;
    }

    private CompilationOutcome run(List<String> command, Path workingDirectory, Path output, Duration timeout)
            throws IOException, InterruptedException {
        Duration effectiveTimeout = capTimeout(timeout);
        long timeoutMillis = effectiveTimeout.toMillis();

        ProcessBuilder builder = new ProcessBuilder(command)
                .directory(workingDirectory.toFile())
                .redirectErrorStream(true)
                .redirectOutput(output.toFile());
        Map<String, String> environment = builder.environment();
        filterEnvironment(environment);

        Process process = builder.start();
        try {
            if (!process.waitFor(timeoutMillis, TimeUnit.MILLISECONDS)) {
                boolean gone = killer.kill(process);
                if (!gone) {
                    return new CompilationOutcome(CompilationOutcome.Kind.CRASHED,
                            diagnostics(output) + "\nthe compiler was killed after " + effectiveTimeout
                                    + " but it did not end");
                }
                return new CompilationOutcome(CompilationOutcome.Kind.TIMED_OUT,
                        diagnostics(output) + "\nthe compiler was killed after " + effectiveTimeout);
            }
        } catch (InterruptedException e) {
            killer.kill(process);
            throw e;
        }
        String diag = diagnostics(output);
        String classificationDiag = classificationDiagnostics(output, diag);
        return new CompilationOutcome(kindOf(process.exitValue(), classificationDiag), diag);
    }

    /**
     * Reads the tail of the diagnostic output and appends it to head text for classification.
     *
     * @param output path of the compiler output file
     * @param headDiagnostics the stored diagnostic text
     * @return diagnostic text containing both head and tail
     * @throws IOException if reading the file fails
     */
    private static String classificationDiagnostics(Path output, String headDiagnostics) throws IOException {
        long fileSize = Files.size(output);
        if (fileSize <= MAX_DIAGNOSTIC_BYTES) {
            return headDiagnostics;
        }
        long tailSize = Math.min(fileSize, TAIL_DIAGNOSTIC_BYTES);
        byte[] tailBytes = new byte[(int) tailSize];
        try (FileChannel channel = FileChannel.open(output, StandardOpenOption.READ)) {
            channel.position(fileSize - tailSize);
            ByteBuffer buf = ByteBuffer.wrap(tailBytes);
            while (buf.hasRemaining()) {
                if (channel.read(buf) < 0) {
                    break;
                }
            }
        }
        return headDiagnostics + "\n" + new String(tailBytes, StandardCharsets.UTF_8);
    }

    /**
     * Decides whose fault a compiler that did not end normally is.
     *
     * @param exitCode    exit code of the compiler
     * @param diagnostics what the compiler printed
     * @return {@code STUDENT_ERROR} when the sources are at fault, {@code CRASHED} when the compiler or the machine is
     */
    static CompilationOutcome.Kind kindOf(int exitCode, String diagnostics) {
        if (exitCode == 0) {
            return CompilationOutcome.Kind.COMPILED;
        }
        if (exitCode == EXIT_SOURCE_ERRORS) {
            // The JVM that runs the compiler also ends with code 1 when it cannot even start (for example when the
            // machine has no memory to reserve): that is not the student's fault.
            return failedToStartTheJvm(diagnostics) ? CompilationOutcome.Kind.CRASHED : CompilationOutcome.Kind.STUDENT_ERROR;
        }
        if ((exitCode == EXIT_SYSTEM_ERROR || exitCode == EXIT_ABNORMAL) && reportsExhaustedResources(diagnostics)) {
            return CompilationOutcome.Kind.STUDENT_ERROR;
        }
        return CompilationOutcome.Kind.CRASHED;
    }

    /**
     * Tells whether the output has a line saying the compiler ran out of memory or stack. A line that the compiler
     * only copied from the student's source (it is followed by the caret line of an error) does not count.
     *
     * @param diagnostics what the compiler printed
     * @return {@code true} when the compiler reported that it ran out of memory or stack
     */
    private static boolean reportsExhaustedResources(String diagnostics) {
        String[] lines = diagnostics.split("\\r?\\n");
        for (int i = 0; i < lines.length; i++) {
            if (isResourceLine(lines[i].trim()) && !isEchoedSource(lines, i)) {
                return true;
            }
        }
        return false;
    }

    private static boolean failedToStartTheJvm(String diagnostics) {
        String[] lines = diagnostics.split("\\r?\\n");
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i].trim();
            boolean startupFailure = line.startsWith("Error occurred during initialization of VM")
                    || line.startsWith("Error: Could not create the Java Virtual Machine");
            if (startupFailure && !isEchoedSource(lines, i)) {
                return true;
            }
        }
        return false;
    }

    private static boolean isResourceLine(String line) {
        if (SYSTEM_OUT_OF_RESOURCES.equals(line)) {
            return true;
        }
        if (line.contains(STACK_OVERFLOW_ERROR)) {
            return line.startsWith(STACK_OVERFLOW_ERROR) || line.startsWith(EXCEPTION_IN_THREAD);
        }
        if (line.contains(OOM_ERROR)) {
            boolean isStudentHeapReason = line.contains(OOM_ERROR + HEAP_SPACE_SUFFIX)
                    || line.contains(OOM_ERROR + GC_OVERHEAD_SUFFIX)
                    || line.endsWith(HEAP_SPACE_SUFFIX)
                    || line.endsWith(GC_OVERHEAD_SUFFIX);
            boolean validPrefix = line.startsWith(TERMINATING_OOM_PREFIX)
                    || line.startsWith(OOM_ERROR)
                    || line.startsWith(EXCEPTION_IN_THREAD);
            return validPrefix && isStudentHeapReason;
        }
        return false;
    }

    private static boolean isEchoedSource(String[] lines, int index) {
        return index + 1 < lines.length && lines[index + 1].trim().startsWith("^");
    }

    static void filterEnvironment(Map<String, String> environment) {
        Map<String, String> allowed = new java.util.HashMap<>();
        for (String key : List.of("PATH", "JAVA_HOME", "LANG", "LC_ALL", "LC_CTYPE", "TZ", "TMPDIR")) {
            if (environment.containsKey(key)) {
                allowed.put(key, environment.get(key));
            }
        }
        environment.clear();
        environment.putAll(allowed);
        environment.put("LC_ALL", "C.UTF-8");
    }

    private static String diagnostics(Path output) throws IOException {
        try (InputStream in = Files.newInputStream(output)) {
            byte[] kept = in.readNBytes(MAX_DIAGNOSTIC_BYTES);
            return decode(kept, in.read() >= 0);
        }
    }

    /**
     * Turns the kept bytes into text. When the output was cut, a character that the cut split in the middle is dropped
     * and a mark is added.
     *
     * @param kept      the bytes that were kept
     * @param truncated whether there was more output than was kept
     * @return the text of the diagnostics
     */
    static String decode(byte[] kept, boolean truncated) {
        String text = new String(kept, StandardCharsets.UTF_8);
        if (!truncated) {
            return text;
        }
        String whole = text.endsWith("\ufffd") ? text.substring(0, text.length() - 1) : text;
        return whole + "\n... diagnostics truncated";
    }
}
