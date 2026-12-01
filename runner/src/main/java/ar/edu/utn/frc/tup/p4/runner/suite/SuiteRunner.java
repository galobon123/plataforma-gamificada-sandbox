package ar.edu.utn.frc.tup.p4.runner.suite;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.HexFormat;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.OptionalLong;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

import ar.edu.utn.frc.tup.p4.runner.limits.CgroupLimits;
import ar.edu.utn.frc.tup.p4.runner.process.ProcessGroup;
import ar.edu.utn.frc.tup.p4.runner.result.Invocation;
import ar.edu.utn.frc.tup.p4.runner.result.InvocationStatus;
import ar.edu.utn.frc.tup.p4.runner.result.SuiteResult;
import ar.edu.utn.frc.tup.p4.runner.result.SuiteStatus;
import ar.edu.utn.frc.tup.p4.runner.result.TestId;
import ar.edu.utn.frc.tup.p4.runner.suites.SuiteSpec;

/**
 * Runs a single suite in its own child JVM and reads its results.
 */
@SuppressWarnings({"PMD.CommentSize", "PMD.CognitiveComplexity",
        "PMD.AvoidInstantiatingObjectsInLoops", "PMD.AssignmentInOperand",
        "PMD.CollapsibleIfStatements", "PMD.GodClass"})
public final class SuiteRunner {

    /** Heap of the suite JVM when the caller does not say: the fixed budget used before it was configurable. */
    public static final int DEFAULT_HEAP_MB = 256;
    /** Maximum allowed size of the results stream. */
    private static final long MAX_STREAM_BYTES = 4L * 1024 * 1024;
    /** Maximum allowed lines for the results. */
    private static final int MAX_LINES = 100_000;
    /** How long to wait for the reader of the results once the child is confirmed gone. */
    private static final long READER_GRACE_MILLIS = 5_000;
    /** Where the runner reports why it did not trust a suite. */
    private static final System.Logger LOG = System.getLogger(SuiteRunner.class.getName());
    /** Exit code representing out of memory in the child. */
    private static final int EXIT_OOM = 3;
    /** Exit code of a SIGKILL: the cgroup OOM killer is only one of its possible senders. */
    private static final int EXIT_SIGKILL = 137;

    private SuiteRunner() {
    }

    /**
     * Executes the suite and parses its results safely.
     *
     * @param spec      the suite specification
     * @param workDir   the working directory for the JVM
     * @param classpath the classpath for the child JVM
     * @return the suite run containing the result and invocations
     */
    public static SuiteRun run(SuiteSpec spec, Path workDir, String classpath) {
        return run(spec, workDir, classpath, DEFAULT_HEAP_MB);
    }

    /**
     * Executes the suite with the given heap for its JVM.
     *
     * @param spec      the suite specification
     * @param workDir   the working directory for the JVM
     * @param classpath the classpath for the child JVM
     * @param heapMb    maximum heap of the child JVM, in MiB
     * @return the suite run containing the result and invocations
     */
    public static SuiteRun run(SuiteSpec spec, Path workDir, String classpath, int heapMb) {
        return run(spec, workDir, classpath, ProcessGroup::killAll, OomKillCounter.ofOwnCgroup(),
                CgroupLimits.defaultRoot()::readCpuPressureTotal, heapMb);
    }

    /**
     * How one suite JVM is launched.
     *
     * @param heapMb     maximum heap of the child JVM, in MiB
     * @param markerBase base path of the files the child leaves in the protocol directory
     */
    private record Launch(int heapMb, Path markerBase) {
    }

    static String heapOption(int heapMb) {
        return "-Xmx" + heapMb + "m";
    }

    /** Kills the process of a suite and what it started. */
    @FunctionalInterface
    interface Killer {

        /**
         * Kills a process and its group.
         *
         * @param process what to kill
         * @return {@code true} when they are confirmed gone
         * @throws InterruptedException if the wait for them is interrupted
         */
        boolean kill(Process process) throws InterruptedException;
    }

    /** Counts the processes killed by the cgroup OOM killer. */
    @FunctionalInterface
    interface OomKills {

        /**
         * Reads the count.
         *
         * @return the count, or empty when it is not known
         */
        OptionalLong read();
    }

    /** Reads CPU stall time in microseconds from cgroup v2 cpu.pressure. */
    @FunctionalInterface
    interface CpuPressure {

        /**
         * Reads the cumulative stall time.
         *
         * @return stall time in microseconds, or empty when not available
         */
        OptionalLong read();
    }

    static SuiteRun run(SuiteSpec spec, Path workDir, String classpath, Killer killer) {
        return run(spec, workDir, classpath, killer, OomKillCounter.ofOwnCgroup());
    }

    static SuiteRun run(SuiteSpec spec, Path workDir, String classpath, Killer killer, OomKills oomKills) {
        return run(spec, workDir, classpath, killer, oomKills, CgroupLimits.defaultRoot()::readCpuPressureTotal);
    }

    static SuiteRun run(SuiteSpec spec, Path workDir, String classpath, Killer killer, OomKills oomKills,
                        CpuPressure cpuPressure) {
        return run(spec, workDir, classpath, killer, oomKills, cpuPressure, DEFAULT_HEAP_MB);
    }

    static SuiteRun run(SuiteSpec spec, Path workDir, String classpath, Killer killer, OomKills oomKills,
                        CpuPressure cpuPressure, int heapMb) {
        Path protocolDir;
        try {
            // The container root filesystem is read-only and /work is the only
            // writable tmpfs, so the protocol directory lives in workDir. It is
            // created as a hidden, owner-only directory (.suite-protocol-*) so
            // a default listing does not show it. Discovery by full listing is
            // still possible because student code shares the UID; accepted per D7.
            protocolDir = SuiteProtocol.createDirectory(workDir);
        } catch (IOException e) {
            return failed(spec);
        }
        try {
            return runWith(spec, workDir, classpath, killer, oomKills, cpuPressure,
                    new Launch(heapMb, protocolDir.resolve(spec.id() + "-" + UUID.randomUUID())));
        } finally {
            SuiteProtocol.deleteQuietly(protocolDir);
        }
    }

    private static SuiteRun runWith(SuiteSpec spec, Path workDir, String classpath, Killer killer, OomKills oomKills,
                                    CpuPressure cpuPressure, Launch launch) {
        final int heapMb = launch.heapMb();
        final Path markerBase = launch.markerBase();
        String javaCommand = ProcessHandle.current().info().command()
                .orElseGet(() -> System.getProperty("java.home") + "/bin/java");

        List<String> command = new ArrayList<>();
        command.add(javaCommand);
        command.add(heapOption(heapMb));
        // Any OutOfMemoryError, in any thread, ends the JVM with exit code 3 (EXIT_OOM) instead of leaving it half alive.
        // That exit runs no Java code, so the JVM first runs a shell command (OnOutOfMemoryError, before the exit) that
        // leaves the marker which corroborates the 3. The path is relative to the working directory of the child and
        // made of safe characters only (SuiteSpec id, a UUID), so nothing needs escaping. The marker is the only thing
        // that is named by a path: the results travel through the pipe of standard output, with no path at all.
        command.add("-XX:OnOutOfMemoryError=: > " + workDir.relativize(SuiteProtocol.oomMarker(markerBase)));
        command.add("-XX:+ExitOnOutOfMemoryError");
        // No attach: nothing can attach to this JVM to read the key out of its heap through the attach API. In-process
        // routes (heap dump through the management beans, Unsafe, reflection) stay open: see 03-aislamiento.md.
        command.add("-XX:+DisableAttachMechanism");
        command.add("-cp");
        command.add(classpath);
        command.add(SuiteChild.class.getName());
        command.addAll(spec.classes());
        for (String method : spec.methods()) {
            command.add("--method");
            command.add(method);
        }

        // Standard output stays a pipe (the results channel); standard error is discarded.
        ProcessBuilder builder = new ProcessBuilder(command)
                .directory(workDir.toFile())
                .redirectError(ProcessBuilder.Redirect.DISCARD);
        builder.environment().clear();

        Process process;
        try {
            process = ProcessGroup.start(builder);
        } catch (IOException e) {
            return failed(spec);
        }
        byte[] key = SuiteEvents.newKey();
        // The reader owns the pipe of the child from here on and releases it, once, when this block ends by any way.
        try (ResultsReader results = openReader(process, key, killer)) {
            deliverKey(process, key);
            return supervise(spec, process, results, killer, oomKills, cpuPressure, markerBase);
        }
    }

    /**
     * Starts the reader from the first byte the child writes: a child that fills the pipe would otherwise block until
     * the timeout. If it cannot start, the child is not left running.
     *
     * @param process the child
     * @param key     the key of the run
     * @param killer  how to stop the child if the reader cannot start
     * @return the reader, which owns the pipe of the child
     */
    private static ResultsReader openReader(Process process, byte[] key, Killer killer) {
        try {
            return ResultsReader.start(process.getInputStream(), key, MAX_STREAM_BYTES, MAX_LINES);
        } catch (RuntimeException | Error e) {
            try {
                killer.kill(process);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
            throw e;
        }
    }

    private static SuiteRun supervise(SuiteSpec spec, Process process, ResultsReader results, Killer killer,
                                      OomKills oomKills, CpuPressure cpuPressure, Path markerBase) {
        // SuiteSpec bounds the timeout to one hour, so the conversion to milliseconds cannot overflow.
        long timeoutMillis = spec.timeout().toMillis();
        boolean timedOut = false;
        boolean interrupted = false;
        boolean killConfirmed;
        Integer exitCode = null;
        OptionalLong oomKillsBefore = oomKills.read();
        OptionalLong stallBefore = cpuPressure.read();
        long startNanos = System.nanoTime();
        try {
            boolean finished = process.waitFor(timeoutMillis, TimeUnit.MILLISECONDS);
            if (!finished) {
                timedOut = true;
            } else {
                exitCode = process.exitValue();
            }
        } catch (InterruptedException e) {
            interrupted = true;
        } finally {
            try {
                killConfirmed = killer.kill(process);
            } catch (InterruptedException e) {
                interrupted = true;
                killConfirmed = false;
            }
        }
        long elapsedNanos = System.nanoTime() - startNanos;
        long wallMs = Math.max(0, TimeUnit.NANOSECONDS.toMillis(elapsedNanos));
        OptionalLong stallAfter = cpuPressure.read();
        Long cpuStallMs = null;
        Long finalWallMs = null;
        if (stallBefore.isPresent() && stallAfter.isPresent() && stallAfter.getAsLong() >= stallBefore.getAsLong()) {
            cpuStallMs = TimeUnit.MICROSECONDS.toMillis(stallAfter.getAsLong() - stallBefore.getAsLong());
            finalWallMs = timedOut ? Math.max(timeoutMillis, wallMs) : wallMs;
        }

        if (interrupted) {
            // The runner was told to stop: this says nothing about the student's code, so it is not a timeout.
            Thread.currentThread().interrupt();
            return failed(spec);
        }
        if (!killConfirmed) {
            // Something of the suite may still be running and would compete with the next suite: do not trust the output.
            return failed(spec);
        }

        // Both exit codes can also come from the student's code (System.exit(3), or killing its own JVM), so each needs
        // proof: the 3 the marker that only the honest out of memory leaves, the SIGKILL a new OOM kill in the cgroup.
        boolean outOfMemory = exitCode != null && (exitCode == EXIT_OOM && SuiteProtocol.hasOomMarker(markerBase)
                || exitCode == EXIT_SIGKILL && oomKilled(oomKillsBefore, oomKills.read()));

        if (exitCode != null && exitCode == EXIT_OOM && !outOfMemory) {
            // Either the student exited with 3 or the shell command of OnOutOfMemoryError (/bin/sh) could not run: say so.
            LOG.log(System.Logger.Level.WARNING,
                    "Suite {0} exited with code 3 but left no out of memory marker; reported as ERROR, not OOM", spec.id());
        }
        SuiteEvents.Verified verified = results.await(READER_GRACE_MILLIS);
        if (verified.rejection() != SuiteEvents.Rejection.NONE) {
            LOG.log(rejectionLevel(verified.rejection(), timedOut || outOfMemory),
                    "Suite {0}: results stream not accepted whole ({1}); {2} verified event(s) kept",
                    spec.id(), verified.rejection(), verified.events().size());
        }
        return parseResult(spec.id(), verified, timedOut, exitCode, outOfMemory, cpuStallMs, finalWallMs);
    }

    /**
     * Hands the key to the child through its standard input and closes it, so the student reads EOF.
     *
     * @param process the child
     * @param key     the key of the run
     */
    private static void deliverKey(Process process, byte[] key) {
        try (OutputStream stdin = process.getOutputStream()) {
            stdin.write((HexFormat.of().formatHex(key) + "\n").getBytes(StandardCharsets.UTF_8));
        } catch (IOException ignored) {
            // The child already ended: it has no results to trust, which is an error below.
        }
    }

    /**
     * How loudly to report a rejected stream. A cut stream is expected when the suite was killed for time or memory, so
     * it is only informative there; anything else (bad lines, or a cut nobody explains) deserves attention.
     * Deliberately only {@code TRUNCATED} is lowered: a timeout or an out of memory whose last write was foreign noise
     * ({@code TRAILING_NOISE}) stays a WARNING, because something other than the writer touched descriptor 1.
     *
     * @param rejection why the stream was not accepted whole
     * @param killed    whether the suite timed out or ran out of memory
     * @return the level to log at
     */
    static System.Logger.Level rejectionLevel(SuiteEvents.Rejection rejection, boolean killed) {
        return rejection == SuiteEvents.Rejection.TRUNCATED && killed
                ? System.Logger.Level.INFO : System.Logger.Level.WARNING;
    }

    private static boolean oomKilled(OptionalLong before, OptionalLong after) {
        return before.isPresent() && after.isPresent() && after.getAsLong() > before.getAsLong();
    }

    private static SuiteRun failed(SuiteSpec spec) {
        return new SuiteRun(new SuiteResult(spec.id(), SuiteStatus.ERROR, List.of()), List.of());
    }

    static SuiteRun parseResult(String suiteId, SuiteEvents.Verified verified, boolean timedOut,
                                Integer exitCode, boolean outOfMemory) {
        return parseResult(suiteId, verified, timedOut, exitCode, outOfMemory, null, null);
    }

    static SuiteRun parseResult(String suiteId, SuiteEvents.Verified verified, boolean timedOut,
                                Integer exitCode, boolean outOfMemory, Long cpuStallMs, Long wallMs) {
        List<SuiteEvents.Event> events = verified.events();
        Set<TestId> discovered = new LinkedHashSet<>();
        List<Invocation> invocations = new ArrayList<>();
        boolean hasFinished = false;

        for (int i = 0; i < events.size(); i++) {
            SuiteEvents.Event event = events.get(i);
            if (event instanceof SuiteEvents.Discovered d) {
                TestId testId = new TestId(d.className(), d.methodName());
                discovered.add(testId);
            } else if (event instanceof SuiteEvents.Result r) {
                TestId testId = new TestId(r.className(), r.methodName());
                InvocationStatus invStatus = parseInvocationStatus(r.status());
                invocations.add(new Invocation(suiteId, testId, r.tags(), invStatus));
            } else if (event instanceof SuiteEvents.Finished && i == events.size() - 1) {
                hasFinished = true;
            }
        }

        Set<TestId> withResult = invocations.stream().map(Invocation::test).collect(Collectors.toSet());
        boolean allDiscoveredHaveResult = withResult.containsAll(discovered);

        // A result for a test that was never discovered cannot come from JUnit: the protocol was written by something
        // else, so the suite is an error (the student's, as the runner itself ended normally) and not a clean run.
        boolean onlyDiscoveredTestsHaveResults = invocations.stream().allMatch(i -> discovered.contains(i.test()));

        boolean zeroExit = exitCode != null && exitCode == 0;
        // A truncated stream never completes: the tail that would say how the child ended is missing.
        SuiteStatus status = determineStatus(timedOut, outOfMemory, !verified.truncated(), hasFinished,
                allDiscoveredHaveResult && zeroExit && onlyDiscoveredTestsHaveResults);

        List<Invocation> filteredInvocations = invocations.stream()
                .filter(i -> discovered.contains(i.test()))
                .collect(Collectors.toList());

        return new SuiteRun(
                new SuiteResult(suiteId, status, new ArrayList<>(discovered), cpuStallMs, wallMs),
                filteredInvocations);
    }

    private static SuiteStatus determineStatus(boolean timedOut, boolean outOfMemory, boolean readable,
                                               boolean finishedLast, boolean allDiscoveredFinished) {
        if (timedOut) {
            return SuiteStatus.TIMEOUT;
        }
        if (outOfMemory) {
            return SuiteStatus.OOM;
        }
        if (readable && finishedLast && allDiscoveredFinished) {
            return SuiteStatus.COMPLETED;
        }
        return SuiteStatus.ERROR;
    }

    private static InvocationStatus parseInvocationStatus(String statusStr) {
        try {
            return InvocationStatus.valueOf(statusStr);
        } catch (IllegalArgumentException e) {
            return InvocationStatus.ERROR;
        }
    }
}
