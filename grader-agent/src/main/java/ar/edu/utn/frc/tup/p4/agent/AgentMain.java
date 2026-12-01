package ar.edu.utn.frc.tup.p4.agent;

import ar.edu.utn.frc.tup.p4.agent.config.AgentConfigException;
import ar.edu.utn.frc.tup.p4.agent.config.WorkDirectory;
import ar.edu.utn.frc.tup.p4.agent.run.ContainerRunner;
import ar.edu.utn.frc.tup.p4.agent.run.DockerClients;
import ar.edu.utn.frc.tup.p4.agent.run.DockerEngine;
import ar.edu.utn.frc.tup.p4.agent.run.RunException;
import ar.edu.utn.frc.tup.p4.agent.run.RunnerContainer;
import ar.edu.utn.frc.tup.p4.agent.run.RunnerJob;
import ar.edu.utn.frc.tup.p4.agent.run.RunnerRun;
import ar.edu.utn.frc.tup.p4.agent.run.SupervisedJob;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.function.Function;

/** Entry point of the grading agent. */
public final class AgentMain {

    /** The job was graded and its result published. */
    public static final int EXIT_OK = 0;
    /** The environment is missing a variable or has an invalid one. */
    public static final int EXIT_CONFIG_ERROR = 2;
    /** The manifest could not be obtained, so the job was not claimed. */
    public static final int EXIT_MANIFEST_ERROR = 3;
    /** The job was claimed and a later step failed. */
    public static final int EXIT_FLOW_ERROR = 4;
    /** Variable the image sets from the GIT_COMMIT build argument. */
    static final String BUILD_COMMIT_VARIABLE = "SANDBOX_BUILD_COMMIT";

    private AgentMain() {
    }

    /** One run of the flow; {@link GradingFlow#run} is one. */
    @FunctionalInterface
    interface Task {
        /**
         * Runs the flow once.
         *
         * @throws GradingFlowException if a step failed
         */
        void run() throws GradingFlowException;
    }

    /** Connects to the Docker daemon; a seam so tests can supply a fake or failing engine. */
    @FunctionalInterface
    interface EngineSupplier {
        /**
         * Opens a connection to the local Docker daemon.
         *
         * @return the connected engine
         * @throws RunException if the daemon cannot be reached
         */
        DockerEngine connect() throws RunException;
    }

    /**
     * Runs the agent with the process environment.
     *
     * @param args unused; the agent is configured through the environment
     */
    public static void main(String[] args) {
        System.err.println(buildLine(System::getenv));
        System.exit(run(System::getenv, System.err));
    }

    /**
     * The line written first on every start, so the log says which build is running.
     *
     * @param env the environment, by variable name
     * @return the build commit the image carries, or unknown when it was built without one
     */
    static String buildLine(Function<String, String> env) {
        String commit = env.apply(BUILD_COMMIT_VARIABLE);
        boolean valid = commit != null && commit.matches("[0-9a-fA-F]{7,40}");
        return "grader-agent: build commit " + (valid ? commit : "unknown");
    }

    /**
     * Testable body of {@code main}: no System.exit, injected environment.
     *
     * @param env the environment, by variable name
     * @param err where one clear line goes on a failure
     * @return the process exit code
     */
    public static int run(Function<String, String> env, PrintStream err) {
        Agent agent;
        Path workDir;
        Duration orphanContainerMaxAge;
        Duration orphanRunMaxAge;
        try {
            agent = Agent.fromEnvironment(env);
            workDir = WorkDirectory.fromEnvironment(env);
            orphanContainerMaxAge = WorkDirectory.orphanContainerMaxAgeFromEnvironment(env);
            orphanRunMaxAge = WorkDirectory.orphanRunMaxAgeFromEnvironment(env);
        } catch (AgentConfigException e) {
            err.println("grader-agent: " + e.getMessage());
            return EXIT_CONFIG_ERROR;
        }
        sweepOrphans(workDir, orphanContainerMaxAge, orphanRunMaxAge, DockerClients::connect, Clock.systemUTC(), err);
        // The daemon is reached on the first run, after the manifest is claimed.
        GradingFlow flow = agent.flow(onDaemon(DockerClients::connect, err), workDir);
        return execute(flow::run, err);
    }

    /**
     * Sweeps orphan {@code run-*} folders and stopped {@code grader-*} containers before starting the run.
     *
     * @param workDir          work directory containing {@code run-*} folders
     * @param containerMaxAge  minimum age for stopped {@code grader-*} containers
     * @param runMaxAge        minimum age for {@code run-*} folders
     * @param engineSupplier   supplier of the Docker engine connection
     * @param clock            clock used to evaluate ages
     * @param err              where non-fatal warnings go
     */
    static void sweepOrphans(Path workDir, Duration containerMaxAge, Duration runMaxAge,
            EngineSupplier engineSupplier, Clock clock, PrintStream err) {
        WorkDirectory.sweepOrphanRuns(workDir, runMaxAge, clock.instant(), err);
        try (DockerEngine engine = engineSupplier.connect()) {
            RunnerContainer.sweepOrphans(engine, containerMaxAge, clock, err);
        } catch (RunException | RuntimeException e) {
            err.println("grader-agent: warning: could not sweep orphan containers (" + e.getClass().getSimpleName()
                    + ")");
        } catch (IOException e) {
            err.println("grader-agent: warning: could not close the docker clients (" + e.getClass().getSimpleName()
                    + ")");
        }
    }

    /**
     * The runner the flow uses: each run, plain or supervised, connects to the daemon and always releases it.
     *
     * @param engineSupplier supplier of the Docker engine connection
     * @param err            where a failure to release goes
     * @return a runner that supports both kinds of job
     */
    static ContainerRunner onDaemon(EngineSupplier engineSupplier, PrintStream err) {
        return new ContainerRunner() {
            @Override
            public RunnerRun run(RunnerJob job, byte[] stdinTar) throws RunException {
                return onEngine(engineSupplier, err, container -> container.run(job, stdinTar));
            }

            @Override
            public RunnerRun runSupervised(SupervisedJob job, byte[] stdin) throws RunException {
                return onEngine(engineSupplier, err, container -> container.runSupervised(job, stdin));
            }
        };
    }

    /** One run against a live engine connection, so {@code onEngine} owns the connect/close around it. */
    @FunctionalInterface
    private interface DaemonCall {
        /**
         * Runs the job on the connected container.
         *
         * @param container the container wrapper bound to the live engine
         * @return the run result
         * @throws RunException when the run cannot be completed
         */
        RunnerRun call(RunnerContainer container) throws RunException;
    }

    private static RunnerRun onEngine(EngineSupplier engineSupplier, PrintStream err, DaemonCall call)
            throws RunException {
        DockerEngine engine = engineSupplier.connect();
        try {
            return call.call(new RunnerContainer(engine, err));
        } finally {
            release(engine, err);
        }
    }

    /**
     * Closes the engine; a failure is reported and never changes the outcome.
     *
     * @param engine the clients of the run
     * @param err    where one warning line goes
     */
    static void release(DockerEngine engine, PrintStream err) {
        try {
            engine.close();
        } catch (IOException e) {
            // The kind only: a message can carry text from the daemon.
            err.println("grader-agent: warning: could not close the docker clients (" + e.getClass().getSimpleName()
                    + ")");
        }
    }

    /**
     * Runs the flow and maps how it ended to an exit code.
     *
     * @param task the flow
     * @param err  where one line goes when it fails
     * @return the process exit code
     */
    static int execute(Task task, PrintStream err) {
        try {
            task.run();
            return EXIT_OK;
        } catch (GradingFlowException e) {
            // A message can carry a name from the student's archive.
            err.println("grader-agent: " + oneLine(e.getMessage()));
            return e.stage() == GradingFlowException.Stage.MANIFEST ? EXIT_MANIFEST_ERROR : EXIT_FLOW_ERROR;
        }
    }

    private static String oneLine(String message) {
        StringBuilder line = new StringBuilder(message.length());
        message.chars().forEach(c -> line.append(Character.isISOControl(c) ? '?' : (char) c));
        return line.toString();
    }
}
