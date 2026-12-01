package ar.edu.utn.frc.tup.p4.agent.run;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import ar.edu.utn.frc.tup.p4.agent.ResultPipeline;
import ar.edu.utn.frc.tup.p4.agent.RunnerOutcome;
import ar.edu.utn.frc.tup.p4.agent.result.AgentResult;
import ar.edu.utn.frc.tup.p4.agent.result.CompilationState;
import ar.edu.utn.frc.tup.p4.agent.result.JobStatus;
import ar.edu.utn.frc.tup.p4.agent.result.SuiteState;
import ar.edu.utn.frc.tup.p4.agent.result.TestStatus;
import ar.edu.utn.frc.tup.p4.runner.suites.SuiteSpec;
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
import org.junit.jupiter.api.io.TempDir;
import com.github.dockerjava.api.exception.NotFoundException;

/**
 * The {@code java21-spring} image run for real behind the layer 1 supervisor, through
 * {@link RunnerContainer#executeSupervised}. Opt-in with {@code -Dsandbox.docker.it=true}; skipped without a daemon or
 * the image.
 *
 * <p>Build the image from the repository root with
 * {@code docker build -f images/java21-spring/Dockerfile --build-arg IMAGE_VERSION=1.0.0 -t grader-agent-it-java21-spring .}
 * and run {@code mvn -pl grader-agent -am verify -Dsandbox.docker.it=true
 * -Dgrader.it.spring.image=grader-agent-it-java21-spring}. A locally built image has no registry digest, so it runs by
 * image id through the package-private path that skips the pin rule. The fixtures are read from
 * {@code -Dgrader.it.spring.fixtures} (default {@code ../test-fixtures/fullstack-web}, relative to the module).
 */
@EnabledIfSystemProperty(named = "sandbox.docker.it", matches = "true")
@Timeout(value = 240, unit = TimeUnit.SECONDS)
class RunnerContainerSpringIntegrationTest {

    private static final SuiteSpec SUITE = new SuiteSpec("greeting", List.of("hidden.GreetingTest"), List.of(),
            Duration.ofSeconds(30));
    private static final RunnerLimits LIMITS = new RunnerLimits(2, 512, 128, 60);

    private static DockerEngine engine;
    private static String imageId;
    private static Path fixturesDir;

    private final ResultPipeline pipeline = new ResultPipeline(1_048_576, 512);

    @BeforeAll
    static void requireDockerImageAndFixtures() throws RunException {
        String image = System.getProperty("grader.it.spring.image", "grader-agent-it-java21-spring");
        fixturesDir = Path.of(System.getProperty("grader.it.spring.fixtures", "../test-fixtures/fullstack-web"));
        assumeTrue(Files.isDirectory(fixturesDir), "no fixtures at " + fixturesDir);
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

    private Graded grade(String fixture, String hint) throws Exception {
        String nonce = SupervisedStdin.newNonce();
        byte[] stdin = SupervisedStdin.encode(nonce, SupervisedStdin.runner(SupervisedJob.RuntimeKind.SPRING), bundle(fixture));
        SupervisedJob job = new SupervisedJob(imageId, LIMITS, hint, SupervisedJob.RuntimeKind.SPRING);
        RunnerRun run = new RunnerContainer(engine, System.err).executeSupervised(job, stdin);
        SupervisedReport report = SupervisedReport.parse(run.evidence().stdout(), nonce);
        return new Graded(run, report, pipeline.buildJavaWeb(run, nonce, List.of(SUITE)));
    }

    // The project at the root of the tar, the shape the grading flow gives the supervisor.
    private static byte[] bundle(String fixture) throws IOException, RunException {
        Path root = fixturesDir.resolve(fixture);
        Map<String, byte[]> files = new TreeMap<>();
        try (Stream<Path> paths = Files.walk(root)) {
            for (Path file : paths.filter(Files::isRegularFile).toList()) {
                files.put(root.relativize(file).toString().replace('\\', '/'), Files.readAllBytes(file));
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
        return graded.report().result() + " / " + graded.report().detail() + "\nstdout: "
                + graded.report().evidence().stdout() + "\nstderr: " + graded.report().evidence().stderr();
    }

    @Test
    void aSpringProjectIsCompiledAndItsSuiteBootsTheApplicationInTheSameJvm() throws Exception {
        String hint = hint("spring");
        Graded graded = grade("spring", hint);

        assertThat(graded.run().outcome()).isEqualTo(new RunnerOutcome.Exited(0));
        assertThat(graded.report().result()).as(trace(graded)).isEqualTo("FINISHED");
        assertThat(graded.report().toolExitCode()).as(trace(graded)).isZero();
        assertThat(graded.report().survivingProcesses()).isZero();
        assertThat(new String(graded.report().junitXml().orElseThrow(), StandardCharsets.UTF_8))
                .contains("classname=\"hidden.GreetingTest\"");
        assertThat(graded.result().status()).isEqualTo(JobStatus.COMPLETED);
        assertThat(graded.result().scoring().compilation().status()).isEqualTo(CompilationState.OK);
        assertThat(graded.result().scoring().suites()).extracting(suite -> suite.status())
                .containsExactly(SuiteState.COMPLETED);
        assertThat(graded.result().scoring().tests()).extracting(test -> test.test().className(),
                        test -> test.test().methodName(), test -> test.status())
                .containsExactlyInAnyOrder(
                        org.assertj.core.groups.Tuple.tuple("hidden.GreetingTest", "greetsTheNameTheCallerSends",
                                TestStatus.PASSED),
                        org.assertj.core.groups.Tuple.tuple("hidden.GreetingTest",
                                "readsTheProjectPropertiesFromTheClasspath", TestStatus.PASSED));
        assertThat(containersOf(hint)).isZero();
    }

    @Test
    void aProjectThatDoesNotCompileIsAGradeAndNotAnInfrastructureFailure() throws Exception {
        String hint = hint("broken");
        Graded graded = grade("spring-broken", hint);

        assertThat(graded.report().result()).as(trace(graded)).isEqualTo("FINISHED");
        assertThat(graded.report().toolExitCode()).as(trace(graded)).isEqualTo(81);
        assertThat(graded.result().status()).isEqualTo(JobStatus.COMPLETED);
        assertThat(graded.result().scoring().compilation().status()).isEqualTo(CompilationState.FAILED);
        assertThat(graded.result().scoring().tests()).isEmpty();
        assertThat(containersOf(hint)).isZero();
    }

    @Test
    void theContainerHasNoNetworkAtAll() throws Exception {
        Graded graded = grade("spring", hint("net"));

        assertThat(graded.result().evidence().stdout()).doesNotContain("Network is unreachable");
        assertThat(graded.report().result()).isEqualTo("FINISHED");
    }
}
