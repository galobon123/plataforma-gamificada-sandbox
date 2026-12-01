package ar.edu.utn.frc.tup.p4.runner.suite;

import java.io.FileDescriptor;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.PrintStream;
import java.nio.CharBuffer;
import java.util.HexFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import org.junit.platform.engine.TestExecutionResult;
import org.junit.platform.engine.support.descriptor.MethodSource;
import org.junit.platform.launcher.Launcher;
import org.junit.platform.launcher.LauncherDiscoveryRequest;
import org.junit.platform.launcher.TestExecutionListener;
import org.junit.platform.launcher.TestIdentifier;
import org.junit.platform.launcher.TestPlan;
import org.junit.platform.launcher.core.LauncherDiscoveryRequestBuilder;
import org.junit.platform.launcher.core.LauncherFactory;
import org.junit.platform.engine.discovery.DiscoverySelectors;

/**
 * Executes a test suite inside an isolated child JVM.
 *
 * <p>Usage: {@code <class>... [--method <name>]...}. The key of the run arrives as one hexadecimal line on standard
 * input; the signed events leave through the descriptor of standard output (see {@link SuiteEvents}).
 */
@SuppressWarnings({"PMD.CommentSize", "PMD.AvoidLiteralsInIfCondition", "PMD.CognitiveComplexity", "PMD.DoNotTerminateVM", "PMD.GodClass",
        "PMD.AvoidFileStream"})
public final class SuiteChild {

    /** Exit code for success. */
    private static final int EXIT_SUCCESS = 0;
    /** Exit code for runtime error or discovery failure. */
    private static final int EXIT_ERROR = 2;
    /** Exit code for out of memory. */
    private static final int EXIT_OOM = 3;
    /** Maximum length for printed method name in error messages. */
    private static final int MAX_METHOD_NAME_LENGTH = 100;

    private SuiteChild() {
    }

    /**
     * Entry point for the child JVM.
     * @param args command line arguments
     */
    public static void main(String... args) {
        try {
            run(args);
            System.exit(EXIT_SUCCESS);
        } catch (OutOfMemoryError e) {
            // No marker here: the student's code can throw an OutOfMemoryError itself. Only the JVM hook leaves it.
            System.exit(EXIT_OOM);
        } catch (Throwable e) {
            System.err.println(e.getMessage());
            System.exit(EXIT_ERROR);
        }
    }

    private static void run(String... args) throws IOException, ClassNotFoundException {
        if (args.length < 1) {
            throw new IllegalArgumentException("Usage: <class>... [--method <name>]...");
        }

        List<String> classes = new ArrayList<>();
        List<String> methods = new ArrayList<>();

        int idx = 0;
        while (idx < args.length) {
            if ("--method".equals(args[idx])) {
                if (idx + 1 >= args.length) {
                    throw new IllegalArgumentException("Missing method name after --method");
                }
                methods.add(args[idx + 1]);
                idx += 2;
            } else {
                classes.add(args[idx]);
                idx++;
            }
        }

        if (!methods.isEmpty() && classes.size() != 1) {
            throw new IllegalArgumentException("If --method is specified, exactly one class must be provided");
        }

        // Before any student class is loaded: take the key off the raw stdin descriptor (the parent closes the pipe
        // right after, so the student reads EOF from System.in, which is never read here) and keep the real stdout for
        // the protocol only. System.out becomes a sink, so an honest println never corrupts the protocol. Descriptor 1
        // stays reachable to hostile code, but without the key whatever it writes there is rejected by the runner.
        // AvoidFileStream: the raw descriptor 0 is the point (System.in would buffer the key); there is no NIO equivalent.
        // Deliberately not closed: closing would free descriptor 0 for the next file the JVM opens, and System.in would
        // then read that file.
        byte[] key = readKey(new FileInputStream(FileDescriptor.in));
        System.setOut(new PrintStream(OutputStream.nullOutputStream()));
        // AvoidFileStream: FileDescriptor.out has no channel/NIO equivalent, and it must be the raw descriptor 1.
        try (OutputStream pipe = new FileOutputStream(FileDescriptor.out)) {
            SuiteEvents.Writer channel = new SuiteEvents.Writer(pipe, key);
            // The writer holds its own copy (inside the Mac): drop the array so one copy less lives in the heap. Copies
            // that remain: the Mac's and the SecretKeySpec's; the hexadecimal text and its buffers are zeroed as a best effort.
            Arrays.fill(key, (byte) 0);

            LauncherDiscoveryRequestBuilder requestBuilder = LauncherDiscoveryRequestBuilder.request();
            if (!methods.isEmpty()) {
                Class<?> clazz = Class.forName(classes.get(0));
                for (String method : methods) {
                    requestBuilder.selectors(DiscoverySelectors.selectMethod(clazz, method));
                }
            } else {
                for (String className : classes) {
                    Class<?> clazz = Class.forName(className);
                    requestBuilder.selectors(DiscoverySelectors.selectClass(clazz));
                }
            }

            LauncherDiscoveryRequest request = requestBuilder.build();
            Launcher launcher = LauncherFactory.create();
            TestPlan testPlan = launcher.discover(request);

            Set<String> discoveredMethods = new HashSet<>();
            for (TestIdentifier root : testPlan.getRoots()) {
                collectDiscoveredMethods(testPlan, root, discoveredMethods);
            }

            if (discoveredMethods.isEmpty()) {
                System.err.println("No tests discovered");
                System.exit(EXIT_ERROR);
            }

            if (!methods.isEmpty()) {
                for (String method : methods) {
                    if (!discoveredMethods.contains(method)) {
                        String bounded = method.length() > MAX_METHOD_NAME_LENGTH
                                ? method.substring(0, MAX_METHOD_NAME_LENGTH) + "..." : method;
                        System.err.println("Requested method not found: " + bounded);
                        System.exit(EXIT_ERROR);
                    }
                }
            }

            Set<String> written = new HashSet<>();
            for (TestIdentifier testIdentifier : testPlan.getRoots()) {
                writeDiscovered(testPlan, testIdentifier, channel, written);
            }

            Map<String, List<PendingResult>> containerBuffers = new HashMap<>();

            launcher.execute(testPlan, new TestExecutionListener() {
                @Override
                public void executionSkipped(TestIdentifier testIdentifier, String reason) {
                    if (hasMethodSource(testIdentifier)) {
                        writeResult(testIdentifier, "SKIPPED", channel);
                    } else {
                        // A class (or a nested class) skipped as a whole: its methods are never reported one by one.
                        testPlan.getDescendants(testIdentifier).stream()
                                .filter(descendant -> descendant.isTest() && hasMethodSource(descendant))
                                .forEach(descendant -> writeResult(descendant, "SKIPPED", channel));
                    }
                }

                @Override
                public void executionFinished(TestIdentifier testIdentifier, TestExecutionResult testExecutionResult) {
                    Optional<TestIdentifier> parentMethodContainer = findParentMethodContainer(testPlan, testIdentifier);
                    if (parentMethodContainer.isPresent()) {
                        String status = statusOf(testExecutionResult);
                        containerBuffers.computeIfAbsent(parentMethodContainer.get().getUniqueId(), k -> new ArrayList<>())
                                .add(new PendingResult(testIdentifier, status));
                        return;
                    }

                    if (!hasMethodSource(testIdentifier)) {
                        if (testExecutionResult.getStatus() == TestExecutionResult.Status.FAILED) {
                            System.exit(EXIT_ERROR);
                        }
                        return;
                    }

                    List<PendingResult> pending = containerBuffers.remove(testIdentifier.getUniqueId());
                    if (pending != null) {
                        for (PendingResult pr : pending) {
                            writeResult(pr.identifier(), pr.status(), channel);
                        }
                    }

                    boolean succeeded = testExecutionResult.getStatus() == TestExecutionResult.Status.SUCCESSFUL;
                    // A container of a method (template, factory) reports only when it fails as a whole: its
                    // invocations report themselves.
                    if (testIdentifier.isTest() || !succeeded) {
                        writeResult(testIdentifier, statusOf(testExecutionResult), channel);
                    }
                }
            });

            channel.write(new SuiteEvents.Finished());
        }
    }

    /**
     * Reads the key of the run from the raw descriptor of standard input and decodes it.
     *
     * <p>It does not go through {@link System#in}: that stream is a buffered one that would keep the hexadecimal line in
     * an internal buffer nobody can clear. The line is read into buffers owned here (the bytes and the characters), both
     * overwritten before returning, as a best effort to keep the text from outliving this call: it cannot be guaranteed,
     * because the native read may copy the bytes through a buffer that is not cleared, and on some JDKs the hexadecimal
     * decoder may materialize a {@code String} from the characters. The key itself is returned for the caller to
     * overwrite; the {@code Mac} that signs keeps one more copy of it (and the {@code SecretKeySpec} used to build it
     * another) for as long as the writer lives. {@code System.in} stays untouched and, once the parent closes the pipe,
     * the student reads EOF from it.
     *
     * @param stdin the descriptor of standard input
     * @return the key; the caller overwrites it when it no longer needs it
     * @throws IOException if standard input cannot be read
     * @throws IllegalArgumentException if the input is not exactly one line of hexadecimal digits
     */
    static byte[] readKey(InputStream stdin) throws IOException {
        byte[] line = new byte[2 * SuiteEvents.KEY_BYTES + 1];
        char[] hex = new char[2 * SuiteEvents.KEY_BYTES];
        try {
            if (stdin.readNBytes(line, 0, line.length) != line.length || line[line.length - 1] != '\n') {
                throw new IllegalArgumentException("Missing key on stdin");
            }
            for (int i = 0; i < hex.length; i++) {
                hex[i] = (char) line[i];
            }
            return HexFormat.of().parseHex(CharBuffer.wrap(hex));
        } finally {
            Arrays.fill(line, (byte) 0);
            Arrays.fill(hex, '\0');
        }
    }

    private static void writeDiscovered(TestPlan testPlan, TestIdentifier identifier, SuiteEvents.Writer channel,
            Set<String> written) throws IOException {
        if (hasMethodSource(identifier) && written.add(getClassName(identifier) + "#" + getMethodName(identifier))) {
            channel.write(new SuiteEvents.Discovered(getClassName(identifier), getMethodName(identifier)));
        }
        for (TestIdentifier child : testPlan.getChildren(identifier)) {
            writeDiscovered(testPlan, child, channel, written);
        }
    }

    /**
     * Whether the identifier is a method, or a container that belongs to one (a template or a factory).
     *
     * @param identifier a node of the test plan
     * @return {@code true} if its source is a method
     */
    private static boolean hasMethodSource(TestIdentifier identifier) {
        return (identifier.isTest() || identifier.isContainer())
                && identifier.getSource().filter(MethodSource.class::isInstance).isPresent();
    }

    private static String statusOf(TestExecutionResult result) {
        return switch (result.getStatus()) {
            case SUCCESSFUL -> "PASSED";
            case ABORTED -> "SKIPPED";
            case FAILED -> result.getThrowable().filter(AssertionError.class::isInstance).isPresent() ? "FAILED" : "ERROR";
        };
    }

    private static void writeResult(TestIdentifier identifier, String status, SuiteEvents.Writer channel) {
        try {
            String className = getClassName(identifier);
            String methodName = getMethodName(identifier);
            List<String> tags = identifier.getTags().stream().map(t -> t.getName()).sorted().collect(Collectors.toList());
            if (className != null && methodName != null) {
                channel.write(new SuiteEvents.Result(className, methodName, tags, status));
            }
        } catch (IOException e) {
            throw new IllegalArgumentException(e);
        }
    }

    private static String getClassName(TestIdentifier identifier) {
        return methodSource(identifier).map(MethodSource::getClassName).orElse(null);
    }

    private static String getMethodName(TestIdentifier identifier) {
        return methodSource(identifier).map(MethodSource::getMethodName).orElse(null);
    }

    private static Optional<MethodSource> methodSource(TestIdentifier identifier) {
        return identifier.getSource().filter(MethodSource.class::isInstance).map(MethodSource.class::cast);
    }

    /**
     * Pending result for a test invocation buffered in memory.
     * @param identifier the test identifier
     * @param status the execution status
     */
    private record PendingResult(TestIdentifier identifier, String status) { }

    /**
     * Finds the parent container node that has a method source if one exists.
     * @param testPlan the active test plan
     * @param identifier the test node
     * @return optional containing the parent method container
     */
    private static Optional<TestIdentifier> findParentMethodContainer(TestPlan testPlan, TestIdentifier identifier) {
        Optional<TestIdentifier> current = testPlan.getParent(identifier);
        while (current.isPresent()) {
            if (hasMethodSource(current.get())) {
                return current;
            }
            current = testPlan.getParent(current.get());
        }
        return Optional.empty();
    }

    /**
     * Recursively collects all discovered test method names.
     * @param testPlan the active test plan
     * @param identifier the current node
     * @param discoveredMethods the set to populate
     */
    private static void collectDiscoveredMethods(TestPlan testPlan, TestIdentifier identifier, Set<String> discoveredMethods) {
        if (hasMethodSource(identifier)) {
            String methodName = getMethodName(identifier);
            if (methodName != null) {
                discoveredMethods.add(methodName);
            }
        }
        for (TestIdentifier child : testPlan.getChildren(identifier)) {
            collectDiscoveredMethods(testPlan, child, discoveredMethods);
        }
    }
}
