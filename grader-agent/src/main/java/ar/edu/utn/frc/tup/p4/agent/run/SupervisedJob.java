package ar.edu.utn.frc.tup.p4.agent.run;

import java.util.Objects;

/**
 * What to run behind the layer 1 supervisor: the image, its limits and the script it is given on stdin. The project and
 * the tests travel in the bundle on stdin, so there are no host folders.
 *
 * @param image  image reference; {@code runSupervised} requires name@sha256:digest
 * @param limits resource limits; the timeout is the one of the whole run
 * @param hint   short label to find the container, like a job id
 * @param kind supervised runtime family
 */
public record SupervisedJob(String image, RunnerLimits limits, String hint, RuntimeKind kind) {

    /**
     * The supervised runtimes and what the container side needs of each, independent of the manifest representation:
     * where its runner script travels in the agent, the report it leaves, its file-size brake, which files of the
     * tests repository reach it and how its bundle is built.
     */
    public enum RuntimeKind {
        /** Vitest on Node ({@code images/node22-vitest}). */
        VITEST("Vitest", new Files("node22-vitest", "runner.sh", "junit.xml"),
                new Brakes(RunnerSpec.FSIZE_LIMIT_BYTES, SupervisedSpec.CPU_SECONDS, SupervisedSpec.WORK_MB),
                TestLanguage.JAVASCRIPT, VitestBundle::assemble, null),
        /** MSTest on .NET ({@code images/dotnet10-mstest}); Roslyn needs a larger file budget. */
        DOTNET(".NET", new Files("dotnet10-mstest", "runner.sh", "results.trx"),
                new Brakes(SupervisedSpec.DOTNET_FILE_BYTES, SupervisedSpec.CPU_SECONDS, SupervisedSpec.WORK_MB),
                TestLanguage.CSHARP, DotnetBundle::assemble,
                new Budget("SANDBOX_DOTNET_SECONDS", SupervisedSpec.DOTNET_MAX_SECONDS)),
        /**
         * An ASP.NET Core service graded in the same {@code dotnet10-mstest} image: the service is started, probed
         * and the hidden HTTP tests run against it over loopback. A different trusted script ({@code runner-web.sh}),
         * a different bundle ({@link DotnetBundle#assembleWeb}) and a different envelope shape, but the same image,
         * file budget and time budget as the console {@link #DOTNET} runtime; a larger working folder, because the
         * service and its EF Core dependencies are built twice ({@link SupervisedSpec#DOTNET_WEB_WORK_MB}).
         */
        DOTNET_WEB(".NET (service)", new Files("dotnet10-mstest", "runner-web.sh", "results.trx"),
                new Brakes(SupervisedSpec.DOTNET_FILE_BYTES, SupervisedSpec.CPU_SECONDS,
                        SupervisedSpec.DOTNET_WEB_WORK_MB), TestLanguage.CSHARP,
                DotnetBundle::assembleWeb, new Budget("SANDBOX_DOTNET_SECONDS", SupervisedSpec.DOTNET_MAX_SECONDS)),
        /**
         * A Spring Boot suite that boots the application inside its own JVM ({@code images/java21-spring}). Boot,
         * JPA and the web layer of a small exercise were measured at 25 s of CPU, so the plain Java brake
         * ({@link SupervisedSpec#CPU_SECONDS}) would kill a healthy run.
         */
        SPRING("Spring Boot", new Files("java21-spring", "runner.sh", "junit.xml"),
                new Brakes(SupervisedSpec.DOTNET_FILE_BYTES, SupervisedSpec.SPRING_CPU_SECONDS, SupervisedSpec.WORK_MB),
                TestLanguage.JAVA, JavaBundle::assemble,
                new Budget("SANDBOX_JAVA_SECONDS", SupervisedSpec.SPRING_MAX_SECONDS));

        /** Name of the runtime in messages. */
        private final String displayName;
        /** Image folder, runner script and report of the runtime. */
        private final Files files;
        /** File-size and CPU brakes of the container. */
        private final Brakes brakes;
        /** Which files of the tests repository reach the runner. */
        private final TestLanguage hiddenTests;
        /** Builds the bundle from the source tarball and the filtered tests. */
        private final Bundler bundler;
        /** The one time budget the phases of the runner script share; null when it has none. */
        private final Budget timeBudget;

        RuntimeKind(String name, Files runnerFiles, Brakes containerBrakes, TestLanguage language,
                    Bundler assembler, Budget budget) {
            this.displayName = name;
            this.files = runnerFiles;
            this.brakes = containerBrakes;
            this.hiddenTests = language;
            this.bundler = assembler;
            this.timeBudget = budget;
        }

        /**
         * The name of the runtime in messages.
         *
         * @return like {@code Vitest}
         */
        public String label() {
            return displayName;
        }

        /**
         * The folder of the image under {@code images/}.
         *
         * @return like {@code node22-vitest}
         */
        public String imageFolder() {
            return files.folder();
        }

        /**
         * Where the runner script travels in the agent: the image does not bake it in.
         *
         * @return the classpath resource
         */
        public String runnerScript() {
            return "/supervised/" + files.folder() + "/" + files.script();
        }

        /**
         * The report the runner script leaves.
         *
         * @return its name, relative to the reports folder
         */
        public String reportName() {
            return files.report();
        }

        /**
         * The file-size brake of the container.
         *
         * @return the {@code fsize} ulimit in bytes
         */
        public long fileBytes() {
            return brakes.maxFileBytes();
        }

        /**
         * The CPU brake of the container.
         *
         * @return the {@code cpu} ulimit in seconds
         */
        public long cpuSeconds() {
            return brakes.cpuSeconds();
        }

        /**
         * The size of the tmpfs working folder of the container.
         *
         * @return the size in MiB
         */
        public long workMb() {
            return brakes.workMb();
        }

        /**
         * The variable that carries the time budget the phases of the runner script share.
         *
         * @return its name, or null when the runner script keeps its own limits
         */
        public String budgetVariable() {
            return timeBudget == null ? null : timeBudget.variable();
        }

        /**
         * The largest value of {@link #budgetVariable()}.
         *
         * @return seconds; meaningful only when the runtime has a budget variable
         */
        public int maxBudgetSeconds() {
            return timeBudget == null ? 0 : timeBudget.maxSeconds();
        }

        /**
         * Which files of the tests repository reach the runner.
         *
         * @return the language of the hidden tests
         */
        public TestLanguage testLanguage() {
            return hiddenTests;
        }

        /**
         * Builds the bundle the supervisor extracts.
         *
         * @param source the source tarball of the student
         * @param tests  the tests, already filtered by {@link #testLanguage()}
         * @return the tar of the bundle
         * @throws RunException if an archive is unsafe, too large or incomplete
         */
        public byte[] assemble(byte[] source, byte[] tests) throws RunException {
            return bundler.assemble(source, tests);
        }
    }

    /**
     * The time budget a runner script shares among its phases, so it honors the timeout of the profile.
     *
     * @param variable   environment variable that carries it, in seconds
     * @param maxSeconds largest value, so the script ends before the supervisor's backstop
     */
    private record Budget(String variable, int maxSeconds) {
    }

    /**
     * Where the container side finds a runtime.
     *
     * @param folder folder of the image under {@code images/}, and of its runner script under {@code supervised/}
     * @param script file name of the trusted runner script under {@code supervised/<folder>/}
     * @param report file the runner script leaves in the reports folder
     */
    private record Files(String folder, String script, String report) {
    }

    /**
     * The kernel brakes of the container.
     *
     * @param maxFileBytes largest file the container may write ({@code fsize} ulimit)
     * @param cpuSeconds   CPU seconds the container may use before the kernel kills it ({@code cpu} ulimit)
     * @param workMb       size of the tmpfs working folder, in MiB
     */
    private record Brakes(long maxFileBytes, long cpuSeconds, long workMb) {
    }

    /** Builds the bundle of a runtime. */
    @FunctionalInterface
    private interface Bundler {
        /**
         * Builds the bundle.
         *
         * @param source the source tarball
         * @param tests  the filtered tests
         * @return the tar of the bundle
         * @throws RunException if an archive is refused
         */
        byte[] assemble(byte[] source, byte[] tests) throws RunException;
    }

    /** Keeps the existing Vitest call contract.
     * @param runnerImage image reference
     * @param runnerLimits resource bounds
     * @param jobHint job label
     */
    public SupervisedJob(String runnerImage, RunnerLimits runnerLimits, String jobHint) {
        this(runnerImage, runnerLimits, jobHint, RuntimeKind.VITEST);
    }

    /** All parts are required. */
    public SupervisedJob {
        Objects.requireNonNull(image, "image");
        Objects.requireNonNull(limits, "limits");
        Objects.requireNonNull(hint, "hint");
        Objects.requireNonNull(kind, "kind");
    }
}
