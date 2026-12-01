package ar.edu.utn.frc.tup.p4.agent.run;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import ar.edu.utn.frc.tup.p4.agent.ResultPipeline;
import ar.edu.utn.frc.tup.p4.agent.RunnerOutcome;
import ar.edu.utn.frc.tup.p4.agent.manifest.VitestSuite;
import ar.edu.utn.frc.tup.p4.agent.result.AgentResult;
import ar.edu.utn.frc.tup.p4.agent.result.CauseCode;
import ar.edu.utn.frc.tup.p4.agent.result.CompilationState;
import ar.edu.utn.frc.tup.p4.agent.result.JobStatus;
import ar.edu.utn.frc.tup.p4.agent.result.SuiteState;
import ar.edu.utn.frc.tup.p4.agent.result.TestStatus;
import com.github.dockerjava.api.command.InspectContainerResponse;
import com.github.dockerjava.api.exception.NotFoundException;
import com.github.dockerjava.api.model.Capability;
import com.github.dockerjava.api.model.Ulimit;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

/**
 * The {@code node22-vitest} image run for real behind the layer 1 supervisor, through {@link RunnerContainer#executeSupervised}.
 * Opt-in with {@code -Dsandbox.docker.it=true}; skipped without a daemon or the image. Each case sends the real
 * {@code runner.sh} and one of the fixture bundles of {@code bundles/node22-vitest} on stdin, decodes the envelope with
 * {@link SupervisedReport} and builds the {@link AgentResult} with {@link ResultPipeline}, as the grading flow does.
 *
 * <p>Build the image from the repository root with
 * {@code docker build -f images/node22-vitest/Dockerfile --build-arg IMAGE_VERSION=1.0.0 -t grader-agent-it-node22-vitest images/}
 * and run {@code mvn -pl grader-agent -am verify -Dsandbox.docker.it=true
 * -Dgrader.it.node22.image=grader-agent-it-node22-vitest}. A locally built image has no registry digest, so it runs
 * by image id through the package-private path that skips the pin rule. The bundles are read from
 * {@code -Dgrader.it.bundles.dir} (default {@code ../bundles/node22-vitest}, relative to the module).
 *
 * <p>Left out on purpose because they only wait for a clock of the image: {@code sleep} and {@code uncooperative-sleep}
 * (30 and 35 s of wall clock), {@code memory-leak}, {@code native-oom} and the generated {@code many-files} bundles. They
 * are covered by {@code bundles/node22-vitest/verify-runner-bundles.sh}. The daemon needs cgroup v2, like the Java runner.
 */
@EnabledIfSystemProperty(named = "sandbox.docker.it", matches = "true")
@Timeout(value = 180, unit = TimeUnit.SECONDS)
class RunnerContainerSupervisedIntegrationTest {

    /** The test file every fixture bundle ships; also the {@code classname} of its report. */
    private static final String TEST_FILE = "solution.test.js";
    private static final Duration SUITE_TIMEOUT = Duration.ofSeconds(30);
    private static final VitestSuite WHOLE_FILE = new VitestSuite("root", List.of(TEST_FILE), List.of(), SUITE_TIMEOUT);
    private static final RunnerLimits LIMITS = new RunnerLimits(2, 512, 128, 60);

    private static DockerEngine engine;
    private static String imageId;
    private static Path bundlesDir;

    private final ResultPipeline pipeline = new ResultPipeline(1_048_576, 512);

    @BeforeAll
    static void requireDockerImageAndBundles() throws RunException {
        String image = System.getProperty("grader.it.node22.image", "grader-agent-it-node22-vitest");
        bundlesDir = Path.of(System.getProperty("grader.it.bundles.dir", "../bundles/node22-vitest"));
        assumeTrue(Files.isDirectory(bundlesDir), "no bundles at " + bundlesDir);
        boolean cgroupV2 = false;
        try {
            engine = DockerClients.connect();
            engine.control().pingCmd().exec();
            imageId = engine.control().inspectImageCmd(image).exec().getId();
            cgroupV2 = "2".equals(String.valueOf(engine.control().infoCmd().exec().getRawValues().get("CgroupVersion")));
        } catch (NotFoundException e) {
            assumeTrue(false, "image " + image + " is not built");
        } catch (RuntimeException e) {
            assumeTrue(false, "no Docker daemon: " + e);
        }
        assumeTrue(cgroupV2, "the daemon does not use cgroup v2");
    }

    /** One run: the container's output, the envelope inside it and the result the agent publishes. */
    private record Graded(RunnerRun run, SupervisedReport report, AgentResult result) {
    }

    private Graded grade(String bundle, String hint) throws Exception {
        String nonce = SupervisedStdin.newNonce();
        byte[] stdin = SupervisedStdin.encode(nonce, SupervisedStdin.runner(SupervisedJob.RuntimeKind.VITEST), bundleTar(bundle));
        SupervisedJob job = new SupervisedJob(imageId, LIMITS, hint);
        RunnerRun run = new RunnerContainer(engine, System.err).executeSupervised(job, stdin);
        SupervisedReport report = SupervisedReport.parse(run.evidence().stdout(), nonce);
        return new Graded(run, report, pipeline.buildVitest(run, nonce, List.of(WHOLE_FILE)));
    }

    private Graded gradeTypeScript(String source, String test, String hint) throws Exception {
        byte[] bundle;
        if (test != null) {
            String root = "owner-repo-0123abc/";
            byte[] student = new TarFixtures.Builder()
                    .file(root + "src/index.ts", source)
                    .file(root + "hidden/index.test.ts", "forged hidden test")
                    .file(root + "visible/index.test.ts", "forged visible test")
                    .build();
            byte[] privateTests = new TarFixtures.Builder()
                    .file(root + "tests/hidden/index.test.ts", test)
                    .file(root + "tests/reference/index.ts", "reference solution")
                    .build();
            byte[] repacked = TestsArchive.repack(privateTests, "tests", TestLanguage.JAVASCRIPT);
            bundle = VitestBundle.assemble(student, repacked);
            assertThat(TarFixtures.files(bundle)).containsOnlyKeys("src/index.ts", "hidden/index.test.ts",
                    ".sandbox-typescript").doesNotContainValue("forged hidden test")
                    .doesNotContainValue("reference solution");
        } else {
            Map<String, byte[]> files = new TreeMap<>();
            files.put(".sandbox-typescript", new byte[0]);
            files.put("src/index.ts", source.getBytes(StandardCharsets.UTF_8));
            bundle = BundleTar.write(files);
        }
        String nonce = SupervisedStdin.newNonce();
        byte[] stdin = SupervisedStdin.encode(nonce, SupervisedStdin.runner(SupervisedJob.RuntimeKind.VITEST),
                bundle);
        SupervisedJob job = new SupervisedJob(imageId, LIMITS, hint);
        RunnerRun run = new RunnerContainer(engine, System.err).executeSupervised(job, stdin);
        SupervisedReport report = SupervisedReport.parse(run.evidence().stdout(), nonce);
        VitestSuite suite = new VitestSuite("typescript", List.of("hidden/index.test.ts"), List.of(), SUITE_TIMEOUT);
        return new Graded(run, report, pipeline.buildVitest(run, nonce, List.of(suite)));
    }

    private static String tsTest() {
        return "import { describe, it, expect } from 'vitest';\n"
                + "import { add_numbers } from '../src/index.js';\n"
                + "describe('addition', () => { it('adds', () => expect(add_numbers(2, 3)).toBe(5)); });\n";
    }

    @Test
    void typeScriptPassesWithTheRealImage() throws Exception {
        Graded graded = gradeTypeScript(
                "export function add_numbers(a: number, b: number): number { return a + b; }\n",
                tsTest(), hint("ts-pass"));

        assertThat(graded.report().result()).as(trace(graded)).isEqualTo("FINISHED");
        assertThat(graded.result().status()).as(trace(graded)).isEqualTo(JobStatus.COMPLETED);
        assertThat(graded.result().scoring().tests()).extracting(test -> test.status())
                .containsExactly(TestStatus.PASSED);
    }

    @Test
    void typeScriptAssertionFailureIsAGrade() throws Exception {
        Graded graded = gradeTypeScript(
                "export function add_numbers(a: number, b: number): number { return a - b; }\n",
                tsTest(), hint("ts-fail"));

        assertThat(graded.result().status()).as(trace(graded)).isEqualTo(JobStatus.COMPLETED);
        assertThat(graded.result().scoring().tests()).extracting(test -> test.status())
                .containsExactly(TestStatus.FAILED);
    }

    @Test
    void typeScriptTypeErrorIsACompilationFailure() throws Exception {
        Graded graded = gradeTypeScript(
                "export function add_numbers(a: number, b: number): number { return 'wrong'; }\n",
                tsTest(), hint("ts-type"));

        assertThat(graded.report().toolExitCode()).as(trace(graded)).isEqualTo(86);
        assertThat(graded.result().status()).as(trace(graded)).isEqualTo(JobStatus.COMPLETED);
        assertThat(graded.result().scoring().compilation().status()).isEqualTo(CompilationState.FAILED);
    }

    @Test
    void typeScriptSyntaxErrorIsACompilationFailure() throws Exception {
        Graded graded = gradeTypeScript(
                "export function add_numbers(a: number, b: number): number { return a +; }\n",
                tsTest(), hint("ts-syntax"));

        assertThat(graded.report().toolExitCode()).as(trace(graded)).isEqualTo(86);
        assertThat(graded.result().scoring().compilation().status()).isEqualTo(CompilationState.FAILED);
    }

    @Test
    void typeScriptWithoutTrustedTestsCannotReceiveASuccessfulGrade() throws Exception {
        Graded graded = gradeTypeScript(
                "export function add_numbers(a: number, b: number): number { return a + b; }\n",
                null, hint("ts-empty"));

        assertThat(graded.result().status()).as(trace(graded)).isEqualTo(JobStatus.INFRA_ERROR);
        assertThat(graded.result().cause().code()).isEqualTo(CauseCode.RESULTS_MISSING);
    }

    @Test
    void typeScriptInfiniteLoopIsATimeout() throws Exception {
        String test = "import { it } from 'vitest';\n"
                + "it('loops', () => { while (true) { /* deliberate */ } });\n";
        Graded graded = gradeTypeScript(
                "export function add_numbers(a: number, b: number): number { return a + b; }\n",
                test, hint("ts-timeout"));

        assertThat(graded.result().status()).as(trace(graded)).isEqualTo(JobStatus.COMPLETED);
        assertThat(graded.result().scoring().suites()).extracting(suite -> suite.status())
                .containsExactly(SuiteState.TIMEOUT);
    }

    // The .js files of the fixture, at the root of the tar: the shape the grading flow gives the supervisor.
    private static byte[] bundleTar(String bundle) throws IOException, RunException {
        Map<String, byte[]> files = new TreeMap<>();
        try (Stream<Path> paths = Files.list(bundlesDir.resolve(bundle))) {
            for (Path file : paths.filter(p -> p.toString().endsWith(".js")).toList()) {
                files.put(file.getFileName().toString(), Files.readAllBytes(file));
            }
        }
        return BundleTar.write(files);
    }

    private static String hint(String what) {
        return "it-" + what + "-" + UUID.randomUUID().toString().substring(0, 8);
    }

    private static long containersOf(String hint) {
        return engine.control().listContainersCmd().withShowAll(true)
                .withLabelFilter(Map.of(RunnerSpec.JOB_LABEL, hint)).exec().size();
    }

    // What the supervisor and the student's code said, to read a failed assertion without a rerun.
    private static String trace(Graded graded) {
        SupervisedReport report = graded.report();
        return report.result() + " / " + report.detail() + "\nstdout: " + report.evidence().stdout()
                + "\nstderr: " + report.evidence().stderr();
    }

    private static String junitOf(Graded graded) {
        return new String(graded.report().junitXml().orElseThrow(), StandardCharsets.UTF_8);
    }

    @Test
    void aPassingSuiteIsCompletedWithTheFileAsClassAndTheDescribePathAsName() throws Exception {
        String hint = hint("pass");
        Graded graded = grade("passing", hint);

        assertThat(graded.run().outcome()).isEqualTo(new RunnerOutcome.Exited(0));
        assertThat(graded.report().result()).isEqualTo("FINISHED");
        assertThat(graded.report().toolExitCode()).as(trace(graded)).isZero();
        assertThat(junitOf(graded)).contains("classname=\"" + TEST_FILE + "\"").contains("add &gt; suma con cero");
        assertThat(graded.result().status()).isEqualTo(JobStatus.COMPLETED);
        assertThat(graded.result().scoring().compilation().status()).isEqualTo(CompilationState.OK);
        assertThat(graded.result().scoring().suites()).extracting(suite -> suite.status())
                .containsExactly(SuiteState.COMPLETED);
        assertThat(graded.result().scoring().tests()).extracting(test -> test.test().className(),
                        test -> test.test().methodName(), test -> test.status())
                .containsExactlyInAnyOrder(
                        org.assertj.core.groups.Tuple.tuple(TEST_FILE, "add > suma dos positivos", TestStatus.PASSED),
                        org.assertj.core.groups.Tuple.tuple(TEST_FILE, "add > suma con cero", TestStatus.PASSED),
                        org.assertj.core.groups.Tuple.tuple(TEST_FILE, "add > suma dos negativos", TestStatus.PASSED));
        assertThat(containersOf(hint)).isZero();
    }

    @Test
    void aFailingTestIsAGradeNotAnInfrastructureFailure() throws Exception {
        Graded graded = grade("failing", hint("fail"));

        assertThat(graded.report().result()).isEqualTo("FINISHED");
        assertThat(graded.report().toolExitCode()).isEqualTo(1);
        assertThat(graded.report().junitXml()).isPresent();
        assertThat(junitOf(graded)).contains("<failure");
        assertThat(graded.result().status()).isEqualTo(JobStatus.COMPLETED);
        assertThat(graded.result().scoring().tests()).extracting(test -> test.test().methodName(),
                        test -> test.status())
                .containsExactlyInAnyOrder(
                        org.assertj.core.groups.Tuple.tuple("add > suma dos positivos", TestStatus.PASSED),
                        org.assertj.core.groups.Tuple.tuple("add > falla a propósito: espera un resultado incorrecto",
                                TestStatus.FAILED));
        assertThat(graded.result().evidence().stdout()).contains("expected 4 to be 5");
    }

    @Test
    void aSyntaxErrorStopsBeforeVitestAndIsACompilationFailure() throws Exception {
        Graded graded = grade("syntax-error", hint("syntax"));

        assertThat(graded.report().result()).isEqualTo("FINISHED");
        assertThat(graded.report().toolExitCode()).isEqualTo(1);
        assertThat(graded.report().junitXml()).isEmpty();
        assertThat(graded.report().evidence().stderr()).contains("SyntaxError: ");
        assertThat(graded.result().status()).isEqualTo(JobStatus.COMPLETED);
        assertThat(graded.result().scoring().compilation().status()).isEqualTo(CompilationState.FAILED);
        assertThat(graded.result().scoring().tests()).isEmpty();
    }

    @Test
    void anInfiniteLoopExhaustsTheCpuBudgetAndTheSuiteIsATimeout() throws Exception {
        String hint = hint("loop");
        Graded graded = grade("infinite-loop", hint);

        assertThat(graded.run().outcome()).as(trace(graded)).isEqualTo(new RunnerOutcome.Exited(44));
        assertThat(graded.report().result()).isEqualTo("CPU_LIMIT");
        assertThat(graded.result().status()).isEqualTo(JobStatus.COMPLETED);
        assertThat(graded.result().scoring().suites()).extracting(suite -> suite.status())
                .containsExactly(SuiteState.TIMEOUT);
        assertThat(graded.result().scoring().tests()).isEmpty();
        assertThat(containersOf(hint)).isZero();
    }

    @Test
    void aTestThatEndsTheProcessWithZeroLeavesNoVerdictAndIsNotChargedToTheStudent() throws Exception {
        Graded graded = grade("early-exit-zero", hint("early"));

        assertThat(graded.report().result()).isEqualTo("FINISHED");
        assertThat(graded.report().toolExitCode()).as(trace(graded)).isZero();
        assertThat(graded.result().status()).isEqualTo(JobStatus.INFRA_ERROR);
        assertThat(graded.result().cause().code()).isEqualTo(CauseCode.RESULTS_MISSING);
    }

    @Test
    void aForgedReportComesBackRawBecauseTheStudentSharesTheProcessWithVitest() throws Exception {
        // Documented limitation (03-aislamiento.md section 10, D22): the sandbox returns the report as it finds it.
        Graded graded = grade("forged-report", hint("forged"));

        assertThat(graded.report().result()).isEqualTo("FINISHED");
        assertThat(graded.report().toolExitCode()).as(trace(graded)).isZero();
        assertThat(junitOf(graded)).contains("verifica aserciones reales").contains("failures=\"0\"");
        assertThat(graded.result().status()).isEqualTo(JobStatus.COMPLETED);
        assertThat(graded.result().scoring().tests()).extracting(test -> test.status())
                .containsExactly(TestStatus.PASSED);
    }

    @Test
    void theContainerHasNoNetworkAtAll() throws Exception {
        // The bundle asserts the exact error of each probe (ENETUNREACH, only loopback...), so a network fails it.
        Graded graded = grade("network-escape", hint("net"));

        assertThat(graded.report().result()).isEqualTo("FINISHED");
        assertThat(graded.report().toolExitCode()).as(trace(graded)).isZero();
        assertThat(graded.result().scoring().tests()).hasSize(4)
                .extracting(test -> test.status()).containsOnly(TestStatus.PASSED);
    }

    @Test
    void theContainerIsCreatedWithTheHardeningOfTheSpec() {
        String hint = hint("spec");
        String name = "grader-" + hint;
        SupervisedJob job = new SupervisedJob(imageId, LIMITS, hint);
        try {
            SupervisedSpec.build(engine.control(), job, name, hint).exec();
            InspectContainerResponse created = engine.control().inspectContainerCmd(name).exec();

            assertThat(created.getConfig().getUser()).isEqualTo("1000:1000");
            assertThat(created.getHostConfig().getReadonlyRootfs()).isTrue();
            assertThat(created.getHostConfig().getNetworkMode()).isEqualTo("none");
            assertThat(created.getHostConfig().getCapDrop()).containsExactly(Capability.ALL);
            assertThat(created.getHostConfig().getSecurityOpts()).contains("no-new-privileges:true");
            assertThat(created.getHostConfig().getPrivileged()).isFalse();
            assertThat(created.getHostConfig().getMemory()).isEqualTo(512L * 1024 * 1024);
            assertThat(created.getHostConfig().getPidsLimit()).isEqualTo(128L);
            assertThat(created.getHostConfig().getUlimits()).extracting(Ulimit::getName, Ulimit::getSoftLong)
                    .containsExactlyInAnyOrder(
                            org.assertj.core.groups.Tuple.tuple("cpu", SupervisedSpec.CPU_SECONDS),
                            org.assertj.core.groups.Tuple.tuple("nofile", SupervisedSpec.OPEN_FILES),
                            org.assertj.core.groups.Tuple.tuple("fsize", RunnerSpec.FSIZE_LIMIT_BYTES));
            assertThat(created.getConfig().getEnv()).contains(SupervisedSpec.MEMORY_ENV + "=512");
            assertThat(created.getHostConfig().getTmpFs()).containsKey("/work");
        } finally {
            engine.control().removeContainerCmd(name).withForce(true).exec();
        }
        assertThat(containersOf(hint)).isZero();
    }
}
