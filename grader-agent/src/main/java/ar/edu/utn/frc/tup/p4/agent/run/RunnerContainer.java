package ar.edu.utn.frc.tup.p4.agent.run;

import ar.edu.utn.frc.tup.p4.agent.RunnerOutcome;
import ar.edu.utn.frc.tup.p4.agent.result.Evidence;
import com.github.dockerjava.api.command.WaitContainerResultCallback;
import com.github.dockerjava.api.exception.ConflictException;
import com.github.dockerjava.api.exception.NotFoundException;
import com.github.dockerjava.api.exception.NotModifiedException;
import com.github.dockerjava.transport.DockerHttpClient.Request;
import com.github.dockerjava.transport.DockerHttpClient.Response;
import java.io.IOException;
import java.io.PrintStream;
import java.time.Clock;
import java.time.Duration;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import java.util.regex.Pattern;

/**
 * Runs the runner image once (HU-3.2-T3): create, attach stdin before start,
 * start, wait up to the deadline, kill if needed, read the output and always
 * remove the container.
 *
 * <p>The bind sources are paths of the host's Docker daemon; see
 * {@link SourceArchive} for why they are the same inside the agent.
 */
public final class RunnerContainer implements ContainerRunner, AnalysisRunner {

    /** Time before the suites: tar extraction and compilation. */
    static final Duration STARTUP_ALLOWANCE = Duration.ofSeconds(20);
    /** Margin over the startup allowance before the agent kills the container. */
    static final Duration KILL_MARGIN = Duration.ofSeconds(10);
    /** Most bytes of each output stream kept as evidence. */
    static final int EVIDENCE_BYTES = 64 * 1024;
    /** Most bytes of standard output kept for a supervised run: the envelope with its reports and both streams. */
    static final int ENVELOPE_BYTES = 4 * 1024 * 1024;

    /** Longest wait for the whole stdin to reach the socket. */
    private static final Duration STDIN_TIMEOUT = Duration.ofSeconds(30);
    /** Time to read the logs once the container stopped. */
    private static final Duration LOGS_TIMEOUT = Duration.ofSeconds(30);
    /** Image reference pinned by digest. */
    private static final Pattern PINNED = Pattern.compile("[^\\s@]+@sha256:[0-9a-f]{64}");
    /** Characters not allowed in a container name or label. */
    private static final Pattern UNSAFE = Pattern.compile("[^A-Za-z0-9_.-]");
    /** Longest job hint kept. */
    private static final int MAX_HINT = 40;
    /** Hex characters of the random name suffix. */
    private static final int SUFFIX = 8;
    /** Nanoseconds per millisecond. */
    private static final long NANOS_PER_MS = 1_000_000L;
    /** Step name of the wait, used in two places. */
    private static final String WAIT = "wait";

    /** Clients of the daemon. */
    private final DockerEngine engine;
    /** Time added to the suites' timeout before the container is killed. */
    private final Duration allowance;
    /** Longest wait for the stdin to be handed to the socket. */
    private final Duration stdinWait;
    /** Where a container that could not be removed is reported. */
    private final PrintStream warnings;

    /**
     * Creates the runner of containers.
     *
     * @param daemon   clients of the local daemon
     * @param report   where a leftover container is reported, usually stderr
     */
    public RunnerContainer(DockerEngine daemon, PrintStream report) {
        this(daemon, STARTUP_ALLOWANCE.plus(KILL_MARGIN), report);
    }

    /**
     * Creates it with another allowance so a test reaches the deadline fast.
     *
     * @param daemon        clients of the local daemon
     * @param killAllowance time added to the suites' timeout before the kill
     * @param report        where a leftover container is reported
     */
    RunnerContainer(DockerEngine daemon, Duration killAllowance, PrintStream report) {
        this(daemon, killAllowance, STDIN_TIMEOUT, report);
    }

    /**
     * Creates it with another stdin wait so a test does not sit through it.
     *
     * @param daemon        clients of the local daemon
     * @param killAllowance time added to the suites' timeout before the kill
     * @param stdinTimeout  longest wait for the stdin to reach the socket
     * @param report        where a leftover container is reported
     */
    RunnerContainer(DockerEngine daemon, Duration killAllowance, Duration stdinTimeout, PrintStream report) {
        this.engine = daemon;
        this.allowance = killAllowance;
        this.stdinWait = stdinTimeout;
        this.warnings = report;
    }

    /**
     * Tells whether an image reference is pinned by digest.
     * @param image the reference, never null
     * @return true for {@code name@sha256:<64 lowercase hex>}
     */
    public static boolean isPinned(String image) {
        return PINNED.matcher(image).matches();
    }

    /**
     * Removes stopped {@code grader-*} containers older than {@code maxAge}.
     *
     * @param daemon clients of the local daemon
     * @param maxAge minimum age for an orphan container to be removed
     * @param clock  clock used to evaluate container age
     * @param report where a non-fatal warning is reported
     */
    public static void sweepOrphans(DockerEngine daemon, Duration maxAge, Clock clock, PrintStream report) {
        OrphanSweep.sweepContainers(daemon, maxAge, clock, report);
    }

    /**
     * Runs the runner; the container is gone when this returns or throws.
     * @param job      what to run, with the image pinned by digest
     * @param stdinTar tar of the hidden tests
     * @return the outcome and the tail of the output
     * @throws RunException if the image is not pinned or the daemon fails
     */
    @Override
    public RunnerRun run(RunnerJob job, byte[] stdinTar) throws RunException {
        if (!isPinned(job.image())) {
            throw new RunException("runner image is not pinned by digest");
        }
        return execute(job, stdinTar);
    }

    /**
     * Same as {@link #run} without the digest rule, for a local image.
     * @param job      what to run, with any image the daemon resolves
     * @param stdinTar tar of the hidden tests
     * @return the outcome and the tail of the output
     * @throws RunException if the daemon fails
     */
    RunnerRun execute(RunnerJob job, byte[] stdinTar) throws RunException {
        String label = safeHint(job.hint());
        String name = "grader-" + label + "-" + UUID.randomUUID().toString().substring(0, SUFFIX);
        try {
            daemon("create", () -> RunnerSpec.build(engine.control(), job, name, label).exec());
            return supervise(name, job.limits(), stdinTar);
        } finally {
            // Removal must run even if interrupted: lift the flag meanwhile.
            boolean interrupted = Thread.interrupted();
            remove(name);
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }
    }

    /**
     * Runs an image behind the layer 1 supervisor: create, attach stdin before start, start, wait up to the deadline,
     * kill if needed, read the output and always remove the container. The envelope the supervisor writes is in the
     * standard output of the result, whole: the tail kept is {@link #ENVELOPE_BYTES}.
     *
     * @param job   what to run, with the image pinned by digest
     * @param stdin nonce, runner script and bundle, as {@link SupervisedStdin} frames them
     * @return the outcome and the output, which holds the envelope
     * @throws RunException if the image is not pinned or the daemon fails
     */
    @Override
    public RunnerRun runSupervised(SupervisedJob job, byte[] stdin) throws RunException {
        if (!isPinned(job.image())) {
            throw new RunException("runner image is not pinned by digest");
        }
        return executeSupervised(job, stdin);
    }

    /**
     * Same as {@link #runSupervised} without the digest rule, for a local image.
     *
     * @param job   what to run, with any image the daemon resolves
     * @param stdin nonce, runner script and bundle
     * @return the outcome and the output
     * @throws RunException if the daemon fails
     */
    RunnerRun executeSupervised(SupervisedJob job, byte[] stdin) throws RunException {
        String label = safeHint(job.hint());
        String name = "grader-" + label + "-" + UUID.randomUUID().toString().substring(0, SUFFIX);
        try {
            daemon("create", () -> SupervisedSpec.build(engine.control(), job, name, label).exec());
            return supervise(name, job.limits(), deliver(name, stdin), ENVELOPE_BYTES);
        } finally {
            boolean interrupted = Thread.interrupted();
            remove(name);
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }
    }

    /**
     * Runs the analysis image: same supervision as {@link #run}, without stdin.
     * @param job what to run, with the image pinned by digest
     * @return the outcome and the tail of the output
     * @throws RunException if the image is not pinned or the daemon fails
     */
    @Override
    public RunnerRun runAnalysis(AnalysisJob job) throws RunException {
        if (!isPinned(job.settings().image())) {
            throw new RunException("runner image is not pinned by digest");
        }
        return executeAnalysis(job);
    }

    /**
     * Same as {@link #runAnalysis} without the digest rule, for a local image.
     * @param job what to run, with any image the daemon resolves
     * @return the outcome and the tail of the output
     * @throws RunException if the daemon fails
     */
    RunnerRun executeAnalysis(AnalysisJob job) throws RunException {
        String label = safeHint(job.settings().hint());
        String name = "grader-" + label + "-" + UUID.randomUUID().toString().substring(0, SUFFIX);
        try {
            daemon("create", () -> AnalysisSpec.build(engine.control(), job, name, label).exec());
            daemon("start", () -> engine.control().startContainerCmd(name).exec());
            return supervise(name, job.settings().limits(), System.nanoTime());
        } finally {
            boolean interrupted = Thread.interrupted();
            remove(name);
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }
    }

    private RunnerRun supervise(String name, RunnerLimits limits, byte[] stdinTar) throws RunException {
        return supervise(name, limits, deliver(name, stdinTar), EVIDENCE_BYTES);
    }

    private RunnerRun supervise(String name, RunnerLimits limits, long startedAt) throws RunException {
        return supervise(name, limits, startedAt, EVIDENCE_BYTES);
    }

    private RunnerRun supervise(String name, RunnerLimits limits, long startedAt, int logBytes)
            throws RunException {
        Duration deadline = Duration.ofSeconds(limits.timeoutSec()).plus(allowance);
        Integer exitCode = await(name, deadline.toMillis() - elapsedMs(startedAt));
        RunnerOutcome outcome;
        if (exitCode == null) {
            outcome = new RunnerOutcome.TimedOut();
        } else if (exitCode != 0 && oomKilled(name)) {
            // Exit 0 wins: the runner survives a suite OOM and wrote results.json.
            outcome = new RunnerOutcome.OomKilled();
        } else {
            outcome = new RunnerOutcome.Exited(exitCode);
        }
        return new RunnerRun(outcome, logs(name, logBytes));
    }

    // Attach before start, or the container could read stdin with nobody
    // there. Closing the attach connection is the end of file. The drain is
    // best effort: if the container died, the socket write fails and the feed
    // never reaches its end. That is not an error here, because the wait and
    // the logs below report the real outcome (exit code, OOM or timeout).
    private long deliver(String name, byte[] stdinTar) throws RunException {
        try (StdinFeed feed = new StdinFeed(stdinTar);
             Response ignored = daemon("attach", () -> engine.raw().execute(attach(name, feed)))) {
            daemon("start", () -> engine.control().startContainerCmd(name).exec());
            long startedAt = System.nanoTime();
            feed.awaitDrained(stdinWait);
            return startedAt;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new RunException("interrupted while sending stdin", e);
        }
    }

    // The exit code, or null when the deadline passed and it was killed.
    private Integer await(String name, long remainingMs) throws RunException {
        try (WaitContainerResultCallback waiting = daemon(WAIT,
                () -> engine.waiter().waitContainerCmd(name).exec(new WaitContainerResultCallback()))) {
            if (waiting.awaitCompletion(Math.max(remainingMs, 0), TimeUnit.MILLISECONDS)) {
                return daemon(WAIT, waiting::awaitStatusCode);
            }
        } catch (IOException e) {
            throw new RunException("docker daemon call failed: wait", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new RunException("interrupted while waiting", e);
        }
        kill(name);
        return null;
    }

    // False if it ended just before the kill; it still counts as timed out.
    private boolean kill(String name) throws RunException {
        try {
            engine.control().killContainerCmd(name).exec();
            return true;
        } catch (ConflictException | NotModifiedException e) {
            return false;
        } catch (RuntimeException e) {
            throw new RunException("docker daemon call failed: kill", e);
        }
    }

    // A failed inspect does not abort the run: the exit code is known.
    private boolean oomKilled(String name) {
        try {
            return Boolean.TRUE.equals(engine.control().inspectContainerCmd(name).exec().getState().getOOMKilled());
        } catch (RuntimeException e) {
            return false;
        }
    }

    private Evidence logs(String name, int logBytes) throws RunException {
        try (LogCollector logs = daemon("logs", () -> engine.control().logContainerCmd(name)
                .withStdOut(true).withStdErr(true).withTailAll().exec(new LogCollector(logBytes)))) {
            if (!logs.awaitCompletion(LOGS_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS)) {
                throw new RunException("docker daemon call timed out: logs");
            }
            return logs.evidence();
        } catch (IOException e) {
            throw new RunException("docker daemon call failed: logs", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new RunException("interrupted while reading logs", e);
        }
    }

    private static Request attach(String name, StdinFeed feed) {
        return Request.builder()
                .method(Request.Method.POST)
                .path("/v" + DockerClients.API_VERSION + "/containers/" + name + "/attach?stream=1&stdin=1")
                .hijackedInput(feed)
                .build();
    }

    // Best effort: a failure must not hide the outcome, but it is reported.
    private void remove(String name) {
        removalFailure(name).ifPresent(kind -> warnings.println(
                "grader-agent: warning: could not remove runner container " + name + " (" + kind + "); it may still exist"));
    }

    // The failure kind, never the daemon message; empty if it is gone.
    private Optional<String> removalFailure(String name) {
        try {
            engine.control().removeContainerCmd(name).withForce(true).withRemoveVolumes(true).exec();
            return Optional.empty();
        } catch (NotFoundException e) {
            return Optional.empty();
        } catch (RuntimeException e) {
            return Optional.of(e.getClass().getSimpleName());
        }
    }

    private static <T> T daemon(String step, Supplier<T> call) throws RunException {
        try {
            return call.get();
        } catch (RuntimeException e) {
            throw new RunException("docker daemon call failed: " + step, e);
        }
    }

    private static String safeHint(String hint) {
        String cleaned = UNSAFE.matcher(hint == null ? "" : hint).replaceAll("-");
        String cut = cleaned.length() > MAX_HINT ? cleaned.substring(0, MAX_HINT) : cleaned;
        return cut.isEmpty() ? "job" : cut;
    }

    private static long elapsedMs(long since) {
        return (System.nanoTime() - since) / NANOS_PER_MS;
    }
}
