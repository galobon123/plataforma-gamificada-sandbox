package ar.edu.utn.frc.tup.p4.agent.run;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import ar.edu.utn.frc.tup.p4.agent.RunnerOutcome;
import ar.edu.utn.frc.tup.p4.agent.run.SourceArchive.PreparedInput;
import ar.edu.utn.frc.tup.p4.agent.run.TarFixtures.Builder;
import com.github.dockerjava.api.exception.NotFoundException;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

/**
 * The runner image run for real through the local Docker daemon. Opt-in with
 * {@code -Dsandbox.docker.it=true}; skipped without a daemon or the image.
 *
 * <p>Build the image from the repository root with
 * {@code docker build -f images/java21-runner/Dockerfile -t grader-agent-it-runner .}
 * and run {@code mvn -pl grader-agent -am verify -Dsandbox.docker.it=true
 * -Dgrader.it.runner.image=grader-agent-it-runner}. A locally built image has no
 * registry digest, so the test runs it by image id through the package-private path.
 * Both cases need a cgroup v2 daemon (the runner reads its limits from there).
 *
 * <p>{@code -Dgrader.it.skipPreflight=true} (default off) runs the same test flow through the
 * production {@code docker-proxy-runner}, whose allow-list rejects on purpose the calls of the
 * preflight ({@code _ping}, {@code info}, {@code images/{id}/json}) and of the leftover assertion
 * ({@code containers/json}). The image is then used by name and the caller (see
 * {@code verify-docker-proxy.sh --it}) checks for leftover containers on the daemon. Every call
 * of the run itself (create, attach, start, wait, kill, json, logs, delete) is unchanged; the
 * scratch directory is created below {@code GRADER_WORK_DIR}, the only place the proxy lets binds come from.
 */
@EnabledIfSystemProperty(named = "sandbox.docker.it", matches = "true")
class RunnerContainerIntegrationTest {

    private static final String ROOT = "owner-repo-0123abc/";
    private static final String TESTS = "template/tests/generated/";
    private static final String SUITES = "{\"schema\":\"sandbox.runner.suites/v1\",\"suites\":"
            + "[{\"id\":\"basic\",\"classes\":[\"ej.GreeterTest\"],\"timeout_seconds\":30}]}";
    private static final String TEST_SOURCE = "package ej;\n"
            + "import org.junit.jupiter.api.Test;\n"
            + "import static org.junit.jupiter.api.Assertions.assertEquals;\n"
            + "public class GreeterTest { @Test void answers() { assertEquals(42, Greeter.answer()); } }\n";

    private static DockerEngine engine;
    private static String imageId;
    private static Path workDir;
    private static final boolean SKIP_PREFLIGHT = Boolean.getBoolean("grader.it.skipPreflight");

    @BeforeAll
    static void requireDockerAndImage() throws Exception {
        String image = System.getProperty("grader.it.runner.image", "grader-agent-it-runner");
        engine = DockerClients.connect();
        boolean cgroupV2 = SKIP_PREFLIGHT;
        if (SKIP_PREFLIGHT) {
            imageId = image;
            // The production proxy only accepts binds below GRADER_WORK_DIR.
            workDir = Files.createTempDirectory(Path.of(System.getenv("GRADER_WORK_DIR")), "grader-agent-it");
            return;
        }
        try {
            engine.control().pingCmd().exec();
            imageId = engine.control().inspectImageCmd(image).exec().getId();
            cgroupV2 = "2".equals(String.valueOf(engine.control().infoCmd().exec().getRawValues().get("CgroupVersion")));
        } catch (NotFoundException e) {
            assumeTrue(false, "image " + image + " is not built");
        } catch (RuntimeException e) {
            assumeTrue(false, "no Docker daemon: " + e);
        }
        // The runner reads its limits from the cgroup v2 files and exits 1 on a v1 daemon.
        assumeTrue(cgroupV2, "the daemon does not use cgroup v2");
        workDir = Files.createTempDirectory("grader-agent-it");
    }

    @AfterAll
    static void cleanUp() throws IOException {
        if (workDir != null) {
            try (var paths = Files.walk(workDir)) {
                paths.sorted(java.util.Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
            }
        }
    }

    private static byte[] student(String body) {
        return new Builder().dir("ej/").file("ej/Greeter.java",
                "package ej;\npublic class Greeter { public static int answer() { " + body + " } }\n").build();
    }

    private static byte[] hiddenTests() throws RunException {
        byte[] tarball = new Builder().file(ROOT + TESTS + "ej/GreeterTest.java", TEST_SOURCE)
                .file(ROOT + TESTS + "grading.yml", "secret: true").build();
        return TestsArchive.repack(tarball, TESTS);
    }

    private PreparedInput prepare(String studentBody) throws RunException {
        PreparedInput input = SourceArchive.open(workDir);
        try {
            SourceArchive.fill(input, new ByteArrayInputStream(student(studentBody)),
                    SUITES.getBytes(StandardCharsets.UTF_8));
        } catch (RunException e) {
            input.close();
            throw e;
        }
        return input;
    }

    private RunnerRun run(RunnerContainer container, PreparedInput input, int timeoutSec, String hint)
            throws RunException {
        RunnerJob job = new RunnerJob(imageId, new RunnerLimits(1, 512, 200, timeoutSec),
                input.inputDir(), input.outputDir(), hint);
        return container.execute(job, hiddenTests());
    }

    private static long containersOf(String hint) {
        if (SKIP_PREFLIGHT) {
            return 0; // containers/json is rejected by the production proxy; the script checks the daemon
        }
        return engine.control().listContainersCmd().withShowAll(true)
                .withLabelFilter(Map.of("sandbox.job", hint)).exec().size();
    }

    @Test
    @Timeout(value = 180, unit = TimeUnit.SECONDS)
    void aPassingProjectExitsZeroLeavesResultsAndNoContainer() throws Exception {
        String hint = "it-pass-" + UUID.randomUUID().toString().substring(0, 8);
        try (PreparedInput input = prepare("return 42;")) {
            RunnerRun run = run(new RunnerContainer(engine, System.err), input, 60, hint);

            assertThat(run.outcome()).as(run.evidence().toString()).isEqualTo(new RunnerOutcome.Exited(0));
            assertThat(input.outputDir().resolve("results.json")).isRegularFile();
            assertThat(Files.readString(input.outputDir().resolve("results.json"))).contains("basic");
        }
        assertThat(containersOf(hint)).isZero();
    }

    @Test
    @Timeout(value = 180, unit = TimeUnit.SECONDS)
    void anInfiniteLoopPastTheDeadlineIsKilledAndTheContainerIsGone() throws Exception {
        String hint = "it-loop-" + UUID.randomUUID().toString().substring(0, 8);
        try (PreparedInput input = prepare("while (true) { } ")) {
            // No startup allowance: the 1 s deadline passes while the runner is still compiling.
            RunnerRun run = run(new RunnerContainer(engine, Duration.ZERO, System.err), input, 1, hint);

            assertThat(run.outcome()).isEqualTo(new RunnerOutcome.TimedOut());
        }
        assertThat(containersOf(hint)).isZero();
    }

    @Test
    @Timeout(value = 180, unit = TimeUnit.SECONDS)
    void aStudentWritingPastFsizeLimitCannotFillDisk() throws Exception {
        String hint = "it-fsize-" + UUID.randomUUID().toString().substring(0, 8);
        String bombBody = "try { "
                + "java.nio.file.Files.write(java.nio.file.Path.of(\"/output/bomb.bin\"), new byte[40 * 1024 * 1024]); "
                + "} catch (Throwable t) { } "
                + "return 42;";
        try (PreparedInput input = prepare(bombBody)) {
            RunnerRun run = run(new RunnerContainer(engine, System.err), input, 60, hint);

            Path bomb = input.outputDir().resolve("bomb.bin");
            if (Files.exists(bomb)) {
                assertThat(Files.size(bomb)).isLessThanOrEqualTo(33_554_432L);
            }
        }
        assertThat(containersOf(hint)).isZero();
    }
}
