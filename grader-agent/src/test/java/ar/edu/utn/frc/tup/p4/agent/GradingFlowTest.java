package ar.edu.utn.frc.tup.p4.agent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.p4.agent.GradingFlow.ComponentSuites;
import ar.edu.utn.frc.tup.p4.agent.api.ApiException;
import ar.edu.utn.frc.tup.p4.agent.api.GradingApi;
import ar.edu.utn.frc.tup.p4.agent.config.AgentConfig;
import ar.edu.utn.frc.tup.p4.agent.credential.BearerToken;
import ar.edu.utn.frc.tup.p4.agent.manifest.ManifestComponentSpec;
import ar.edu.utn.frc.tup.p4.agent.manifest.ManifestParser;
import ar.edu.utn.frc.tup.p4.agent.manifest.ManifestRunner;
import ar.edu.utn.frc.tup.p4.agent.result.AgentResult;
import ar.edu.utn.frc.tup.p4.agent.result.CompilationState;
import ar.edu.utn.frc.tup.p4.agent.result.Evidence;
import ar.edu.utn.frc.tup.p4.agent.result.JobStatus;
import ar.edu.utn.frc.tup.p4.agent.run.ContainerRunner;
import ar.edu.utn.frc.tup.p4.agent.run.RunException;
import ar.edu.utn.frc.tup.p4.agent.run.RunnerJob;
import ar.edu.utn.frc.tup.p4.agent.run.RunnerLimits;
import ar.edu.utn.frc.tup.p4.agent.run.RunnerRun;
import ar.edu.utn.frc.tup.p4.agent.run.SupervisedFixtures;
import ar.edu.utn.frc.tup.p4.agent.run.SupervisedJob;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.OptionalLong;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;
import org.apache.commons.compress.archivers.tar.TarArchiveEntry;
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream;
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** The flow of one job: manifest, archives, container, result (HU-3.2-T3, T4). */
@Timeout(30)
class GradingFlowTest {

    private static final JsonMapper PARSER = JsonMapper.builder().build();
    private static final String BASE_PATH = "/api/sandbox/public";
    private static final String JOB = BASE_PATH + "/grading-jobs/42";
    private static final String TESTS_ROOT = "owner-repo-0123abc/template/tests/generated/";
    private static final String MANIFEST = """
            {
              "schema_version": 1,
              "job_id": "42",
              "runner": {
                "image": "ghcr.io/org/runner-java21-junit@sha256:%s",
                "limits": {"cpus": 2, "memory_mb": 2048, "pids": 512, "timeout_sec": 120,
                           "max_result_bytes": 1048576}
              },
              "material": {"source": "/grading-jobs/42/source.tar", "tests": "/grading-jobs/42/tests.tar",
                           "tests_path": "template/tests/generated"},
              "overlay": "TESTS_OVERRIDE_SOURCE",
              "suites": [
                {"id": "basicos", "classes": ["ej4.BasicTest"], "methods": ["suma"], "timeout_seconds": 120}
              ],
              "result": "/grading-jobs/42/result"
            }
            """.formatted("a".repeat(64));
    private static final String TESTS_WRAPPER = "owner-repo-0123abc/";
    private static final String MANIFEST_V3 = """
            {
              "schema_version": 3,
              "job_id": "42",
              "material": {"source": "/grading-jobs/42/source.tar", "tests": "/grading-jobs/42/tests.tar",
                           "tests_path": "template/tests/generated"},
              "overlay": "TESTS_OVERRIDE_SOURCE",
              "components": [
                {"component_id": "api-a", "source_root": "backend/api-a", "tests_root": "tests/api-a",
                 "depends_on": [],
                 "runner": {"image": "ghcr.io/org/runner-java21-junit@sha256:%1$s", "kind": "junit",
                            "limits": {"cpus": 2, "memory_mb": 2048, "pids": 512, "timeout_sec": 120,
                                       "max_result_bytes": 1048576}}},
                {"component_id": "web-ui", "source_root": "backend/web-ui", "tests_root": "tests/web-ui",
                 "depends_on": [],
                 "runner": {"image": "ghcr.io/org/runner-java21-junit@sha256:%2$s", "kind": "junit",
                            "limits": {"cpus": 2, "memory_mb": 2048, "pids": 512, "timeout_sec": 120,
                                       "max_result_bytes": 1048576}}}
              ],
              "selected_components": ["api-a", "web-ui"],
              "suites": [
                {"id": "a-basic", "component_id": "api-a", "classes": ["ej4.BasicTest"], "methods": ["suma"],
                 "timeout_seconds": 120},
                {"id": "web-basic", "component_id": "web-ui", "classes": ["ej4.WebTest"], "methods": ["ping"],
                 "timeout_seconds": 120}
              ],
              "result": "/grading-jobs/42/result"
            }
            """.formatted("a".repeat(64), "b".repeat(64));

    @TempDir
    Path workDir;

    private final List<String> requests = new CopyOnWriteArrayList<>();
    private final List<JsonNode> posted = new CopyOnWriteArrayList<>();
    private final List<Integer> postedBytes = new CopyOnWriteArrayList<>();
    private final List<Duration> pauses = new ArrayList<>();
    private final AtomicInteger notReadyReplies = new AtomicInteger();
    private volatile int manifestStatus = 200;
    private volatile String manifestBody = MANIFEST;
    private volatile int sourceStatus = 200;
    private volatile byte[] sourceTar;
    private volatile byte[] testsTar;
    private volatile int resultStatus = 204;
    private volatile String resultProblem = "";
    /** Statuses the result route answers first, one per post; then resultStatus. */
    private final Queue<Integer> resultScript = new ConcurrentLinkedQueue<>();
    private volatile String resultRetryAfter;
    /** How many result posts the server holds for 2 s before it answers. */
    private final AtomicInteger resultStalls = new AtomicInteger();
    private HttpServer server;

    @BeforeEach
    void startServer() throws IOException {
        sourceTar = tar("src/A.java", "class A {}");
        testsTar = tar(TESTS_ROOT + "ej4/BasicTest.java", "class BasicTest {}");
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", exchange -> {
            String path = exchange.getRequestURI().getPath();
            requests.add(exchange.getRequestMethod() + " " + path.substring(BASE_PATH.length()));
            byte[] body = new byte[0];
            int status = 200;
            if (path.equals(JOB + "/manifest") && notReadyReplies.getAndDecrement() > 0) {
                exchange.getResponseHeaders().add("Content-Type", "application/problem+json");
                reply(exchange, 409, "{\"code\":\"JOB_NOT_READY\"}".getBytes(StandardCharsets.UTF_8));
                return;
            }
            if (path.equals(JOB + "/manifest")) {
                status = manifestStatus;
                body = manifestBody.getBytes(StandardCharsets.UTF_8);
            } else if (path.equals(JOB + "/source.tar")) {
                status = sourceStatus;
                body = sourceTar;
            } else if (path.equals(JOB + "/tests.tar")) {
                body = testsTar;
            } else if (path.equals(JOB + "/result")) {
                byte[] sent = exchange.getRequestBody().readAllBytes();
                postedBytes.add(sent.length);
                posted.add(PARSER.readTree(sent));
                if (resultStalls.getAndDecrement() > 0) {
                    try {
                        Thread.sleep(2_000);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                }
                Integer scripted = resultScript.poll();
                status = scripted != null ? scripted : resultStatus;
                if (resultRetryAfter != null) {
                    exchange.getResponseHeaders().add("Retry-After", resultRetryAfter);
                }
                body = resultProblem.getBytes(StandardCharsets.UTF_8);
            }
            reply(exchange, status, status == 200 || status >= 400 ? body : new byte[0]);
        });
        // A stalled post must not hold back the retry that follows it.
        server.setExecutor(Executors.newCachedThreadPool(task -> {
            Thread thread = new Thread(task);
            thread.setDaemon(true);
            return thread;
        }));
        server.start();
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
    }

    private static void reply(HttpExchange exchange, int status, byte[] body) throws IOException {
        exchange.sendResponseHeaders(status, body.length == 0 ? -1 : body.length);
        if (body.length > 0) {
            exchange.getResponseBody().write(body);
        }
        exchange.close();
    }

    private static byte[] tar(String... namesAndContents) {
        try (ByteArrayOutputStream bytes = new ByteArrayOutputStream()) {
            try (TarArchiveOutputStream out = new TarArchiveOutputStream(bytes)) {
                for (int i = 0; i < namesAndContents.length; i += 2) {
                    byte[] data = namesAndContents[i + 1].getBytes(StandardCharsets.UTF_8);
                    TarArchiveEntry entry = new TarArchiveEntry(namesAndContents[i]);
                    entry.setSize(data.length);
                    out.putArchiveEntry(entry);
                    out.write(data);
                    out.closeArchiveEntry();
                }
            }
            return bytes.toByteArray();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private GradingApi api() {
        AgentConfig config = new AgentConfig("42",
                URI.create("http://localhost:" + server.getAddress().getPort() + BASE_PATH));
        return GradingApi.create(config, () -> new BearerToken("token"), 1024 * 1024);
    }

    private GradingFlow flow(ContainerRunner runner) {
        return new GradingFlow(api(), runner, workDir, pauses::add);
    }

    private long leftovers() throws IOException {
        try (Stream<Path> files = Files.list(workDir)) {
            return files.count();
        }
    }

    /** Remembers the job and what the run folder held while the container ran. */
    private final class FakeRunner implements ContainerRunner {
        private final List<RunnerJob> jobs = new ArrayList<>();
        private final List<byte[]> stdins = new ArrayList<>();
        private final List<Boolean> inputsSeen = new ArrayList<>();
        private RunnerOutcome outcome = new RunnerOutcome.TimedOut();
        private Evidence evidence = new Evidence("out", "err", false);
        private RunException failure;
        private RuntimeException crash;
        private java.util.function.BiConsumer<RunnerJob, Integer> onRun;
        /** Outcomes for successive calls; falls back to {@link #outcome} once exhausted. */
        private final Queue<RunnerOutcome> outcomes = new LinkedList<>();
        /** The call (1-based) on which to throw {@link #failure} instead of running; -1 (default) means every call. */
        private int failOnCall = -1;

        @Override
        public RunnerRun run(RunnerJob job, byte[] stdinTar) throws RunException {
            jobs.add(job);
            stdins.add(stdinTar);
            boolean hasSource = Files.exists(job.inputDir().resolve("src/A.java"))
                    || Files.exists(job.inputDir().resolve("owner-repo-0123abc/src/A.java"));
            inputsSeen.add(Files.exists(job.inputDir().resolve("suites.json"))
                    && hasSource && Files.isDirectory(job.outputDir()));
            if (onRun != null) {
                onRun.accept(job, jobs.size());
            }
            if (failure != null && (failOnCall < 0 || jobs.size() == failOnCall)) {
                throw failure;
            }
            if (crash != null) {
                throw crash;
            }
            RunnerOutcome thisOutcome = outcomes.isEmpty() ? outcome : outcomes.poll();
            return new RunnerRun(thisOutcome, evidence);
        }

        private final List<SupervisedJob> supervisedJobs = new ArrayList<>();
        private final List<byte[]> supervisedStdins = new ArrayList<>();
        private java.util.function.BiFunction<SupervisedJob, byte[], RunnerRun> onRunSupervised;

        @Override
        public RunnerRun runSupervised(SupervisedJob job, byte[] stdin) throws RunException {
            supervisedJobs.add(job);
            supervisedStdins.add(stdin);
            if (onRunSupervised != null) {
                return onRunSupervised.apply(job, stdin);
            }
            return new RunnerRun(new RunnerOutcome.Exited(0), evidence);
        }
    }

    @Test
    void runsTheContainerWithTheManifestLimitsAndPublishesTheOutcome() throws Exception {
        FakeRunner runner = new FakeRunner();

        flow(runner).run();

        assertThat(requests).containsExactly("GET /grading-jobs/42/manifest", "GET /grading-jobs/42/source.tar",
                "GET /grading-jobs/42/tests.tar", "POST /grading-jobs/42/result");
        RunnerJob job = runner.jobs.get(0);
        assertThat(job.image()).endsWith("a".repeat(64));
        assertThat(job.limits().memoryMb()).isEqualTo(2048);
        assertThat(job.limits().timeoutSec()).isEqualTo(120);
        assertThat(job.hint()).isEqualTo("42");
        assertThat(runner.inputsSeen).containsExactly(true);
        assertThat(tarNames(runner.stdins.get(0))).containsExactly("ej4/BasicTest.java");
        assertThat(posted).singleElement()
                .satisfies(body -> assertThat(body.path("status").asString()).isEqualTo("INFRA_ERROR"))
                .satisfies(body -> assertThat(body.path("cause").path("code").asString()).isEqualTo("wall_clock_exceeded"))
                .satisfies(GradingFlowTest::assertNamesTheJob);
        assertThat(leftovers()).isZero();
    }

    @Test
    void aResultCutToTheCapStillFitsWithTheJobIdAroundIt() throws Exception {
        manifestBody = MANIFEST.replace("\"max_result_bytes\": 1048576", "\"max_result_bytes\": 4096");
        FakeRunner runner = new FakeRunner();
        runner.evidence = new Evidence("x".repeat(10_000), "", false);

        flow(runner).run();

        assertThat(postedBytes).singleElement().satisfies(size -> assertThat(size).isLessThanOrEqualTo(4096));
        assertThat(posted.get(0).path("evidence").path("truncated").asBoolean()).isTrue();
        assertNamesTheJob(posted.get(0));
    }

    @Test
    void aRunnerThatFailedIsStillPublishedThroughThePipeline() throws Exception {
        FakeRunner runner = new FakeRunner();
        runner.outcome = new RunnerOutcome.Exited(3);

        flow(runner).run();

        assertInfraError("runner_failed");
        assertThat(leftovers()).isZero();
    }

    @Test
    void aManifestFailureIsReportedAsSuchAndNothingIsPublished() throws IOException {
        manifestStatus = 409;
        FakeRunner runner = new FakeRunner();

        assertThatThrownBy(() -> flow(runner).run())
                .isInstanceOfSatisfying(GradingFlowException.class,
                        e -> assertThat(e.stage()).isEqualTo(GradingFlowException.Stage.MANIFEST))
                .hasCauseInstanceOf(ApiException.class);
        assertThat(requests).containsExactly("GET /grading-jobs/42/manifest");
        assertThat(pauses).isEmpty();
        assertThat(runner.jobs).isEmpty();
        assertThat(posted).isEmpty();
        assertThat(leftovers()).isZero();
    }

    @Test
    void aManifestAnsweredButInvalidPublishesAnInfraErrorBecauseTheJobIsClaimed() throws Exception {
        manifestBody = MANIFEST.replace("\"overlay\"", "\"unknown_key\": 1, \"overlay\"");
        FakeRunner runner = new FakeRunner();

        assertAfterManifest(runner, ApiException.class);
        assertThat(requests).containsExactly("GET /grading-jobs/42/manifest", "POST /grading-jobs/42/result");
        assertThat(runner.jobs).isEmpty();
        assertInfraError("manifest_rejected");
    }

    @Test
    void aManifestOverTheSizeCapPublishesAnInfraError() throws Exception {
        manifestBody = " ".repeat(ManifestParser.MAX_BYTES + 1);
        FakeRunner runner = new FakeRunner();

        assertAfterManifest(runner, ApiException.class);
        assertThat(requests).containsExactly("GET /grading-jobs/42/manifest", "POST /grading-jobs/42/result");
        assertInfraError("manifest_rejected");
    }

    @Test
    void aManifestWithMalformedJsonPublishesAnInfraErrorBecauseTheJobIsClaimed() throws Exception {
        manifestBody = "{not-even-valid-json";
        FakeRunner runner = new FakeRunner();

        assertAfterManifest(runner, ApiException.class);
        assertThat(requests).containsExactly("GET /grading-jobs/42/manifest", "POST /grading-jobs/42/result");
        assertThat(runner.jobs).isEmpty();
        assertInfraError("manifest_rejected");
        assertThat(posted.get(0).path("job_id").asString()).isEqualTo("42");
    }

    @Test
    void aJobThatIsNotReadyIsAskedAgainUntilItIs() throws Exception {
        notReadyReplies.set(2);

        flow(new FakeRunner()).run();

        assertThat(requests).startsWith("GET /grading-jobs/42/manifest", "GET /grading-jobs/42/manifest",
                "GET /grading-jobs/42/manifest", "GET /grading-jobs/42/source.tar");
        assertThat(pauses).containsExactly(GradingFlow.NOT_READY_PAUSE, GradingFlow.NOT_READY_PAUSE);
        assertThat(posted).hasSize(1);
    }

    @Test
    void theWaitForAJobThatIsNotReadyLastsAboutAMinute() {
        Duration total = GradingFlow.NOT_READY_PAUSE.multipliedBy(GradingFlow.MANIFEST_ATTEMPTS - 1);

        assertThat(GradingFlow.NOT_READY_PAUSE).isEqualTo(Duration.ofSeconds(2));
        assertThat(total).isBetween(Duration.ofSeconds(55), Duration.ofSeconds(65));
    }

    @Test
    void aJobThatNeverGetsReadyEndsAsAManifestFailureAfterABoundedWait() {
        notReadyReplies.set(Integer.MAX_VALUE);
        FakeRunner runner = new FakeRunner();

        assertThatThrownBy(() -> flow(runner).run())
                .isInstanceOfSatisfying(GradingFlowException.class,
                        e -> assertThat(e.stage()).isEqualTo(GradingFlowException.Stage.MANIFEST))
                .hasMessageContaining("JOB_NOT_READY");
        assertThat(requests).hasSize(GradingFlow.MANIFEST_ATTEMPTS).containsOnly("GET /grading-jobs/42/manifest");
        assertThat(pauses).hasSize(GradingFlow.MANIFEST_ATTEMPTS - 1);
        assertThat(runner.jobs).isEmpty();
        assertThat(posted).isEmpty();
    }

    @Test
    void aWaitInterruptedBeforeTheClaimPublishesNothing() {
        notReadyReplies.set(1);
        GradingFlow interrupted = new GradingFlow(api(), new FakeRunner(), workDir, time -> {
            throw new InterruptedException();
        });

        assertThatThrownBy(interrupted::run)
                .isInstanceOfSatisfying(GradingFlowException.class,
                        e -> assertThat(e.stage()).isEqualTo(GradingFlowException.Stage.MANIFEST))
                .hasCauseInstanceOf(InterruptedException.class);
        assertThat(Thread.interrupted()).isTrue();
        assertThat(posted).isEmpty();
    }

    @Test
    void aFailedDownloadPublishesAnInfraErrorAndEndsAfterTheManifest() throws Exception {
        sourceStatus = 404;
        FakeRunner runner = new FakeRunner();

        assertAfterManifest(runner, ApiException.class);
        assertThat(runner.jobs).isEmpty();
        assertInfraError("download_failed");
    }

    @Test
    void aCorruptSourceArchivePublishesAnInfraError() throws Exception {
        sourceTar = "this is not a tar".repeat(100).getBytes(StandardCharsets.UTF_8);
        FakeRunner runner = new FakeRunner();

        assertAfterManifest(runner, RunException.class);
        assertThat(runner.jobs).isEmpty();
        assertInfraError("source_archive_rejected");
    }

    @Test
    void aTruncatedSourceArchivePublishesAnInfraError() throws Exception {
        sourceTar = Arrays.copyOf(tar("src/A.java", "class A {}".repeat(200)), 700);
        FakeRunner runner = new FakeRunner();

        assertAfterManifest(runner, RunException.class);
        assertThat(runner.jobs).isEmpty();
        assertInfraError("source_archive_rejected");
    }

    @Test
    void aFileAndDirectoryClashInTheSourceArchivePublishesAnInfraError() throws Exception {
        sourceTar = tar("src", "a file", "src/A.java", "class A {}");
        FakeRunner runner = new FakeRunner();

        assertAfterManifest(runner, RunException.class);
        assertThat(runner.jobs).isEmpty();
        assertInfraError("source_archive_rejected");
    }

    @Test
    void aCorruptTestsArchivePublishesAnInfraError() throws Exception {
        testsTar = "this is not a tar".repeat(100).getBytes(StandardCharsets.UTF_8);
        FakeRunner runner = new FakeRunner();

        assertAfterManifest(runner, RunException.class);
        assertThat(runner.jobs).isEmpty();
        assertInfraError("tests_archive_rejected");
    }

    @Test
    void aTestsArchiveWithoutTestSourcePublishesAnInfraError() throws Exception {
        testsTar = tar("elsewhere/BasicTest.java", "class BasicTest {}");
        FakeRunner runner = new FakeRunner();

        assertAfterManifest(runner, RunException.class);
        assertThat(runner.jobs).isEmpty();
        assertInfraError("tests_archive_rejected");
    }

    @Test
    void aDaemonFailurePublishesAnInfraErrorAndRemovesTheRunFolder() throws Exception {
        FakeRunner runner = new FakeRunner();
        runner.failure = new RunException("daemon is down");

        assertAfterManifest(runner, RunException.class);
        assertThat(runner.jobs).hasSize(1);
        assertInfraError("runner_unavailable");
        assertThat(posted.get(0).path("cause").path("detail").asString()).isEqualTo("daemon is down");
    }

    @Test
    void anUnexpectedFailureAfterTheManifestPublishesAnInfraErrorWithoutItsMessage() throws Exception {
        FakeRunner runner = new FakeRunner();
        runner.crash = new IllegalStateException("secret-student-file.java");

        assertAfterManifest(runner, IllegalStateException.class);
        assertInfraError("internal_error");
        assertThat(posted.get(0).path("cause").path("detail").asString())
                .contains("IllegalStateException").doesNotContain("secret");
    }

    @Test
    void aStaleClaimOnTheResultIsNotAnsweredWithAFallback() throws Exception {
        resultStatus = 409;
        resultProblem = "{\"code\":\"SANDBOX_STALE_CLAIM\"}";

        assertThatThrownBy(() -> flow(new FakeRunner()).run())
                .isInstanceOfSatisfying(GradingFlowException.class,
                        e -> assertThat(e.stage()).isEqualTo(GradingFlowException.Stage.AFTER_MANIFEST))
                .hasMessageContaining("INFRA_ERROR not sent")
                .hasCauseInstanceOf(ApiException.class);
        assertThat(posted).hasSize(1);
        assertThat(posted.get(0).path("status").asString()).isEqualTo("INFRA_ERROR");
        assertThat(leftovers()).isZero();
    }

    @Test
    void aStaleClaimOnADownloadIsNotAnsweredWithAFallbackEither() throws Exception {
        sourceStatus = 409;

        assertAfterManifest(new FakeRunner(), ApiException.class);
        assertThat(posted).isEmpty();
    }

    @Test
    void aRunFolderThatCannotBeCreatedPublishesAnInfraError() throws Exception {
        Path notADirectory = Files.createFile(workDir.resolve("not-a-directory"));
        GradingFlow flow = new GradingFlow(api(), new FakeRunner(), notADirectory, pauses::add);

        assertThatThrownBy(flow::run)
                .isInstanceOfSatisfying(GradingFlowException.class,
                        e -> assertThat(e.stage()).isEqualTo(GradingFlowException.Stage.AFTER_MANIFEST))
                .hasCauseInstanceOf(RunException.class);
        assertInfraError("run_folder_unavailable");
    }

    @ParameterizedTest
    @ValueSource(ints = {400, 413})
    void aResultRejectedAsInvalidOrTooLargeIsPublishedAgainAsAnInfraError(int status) throws Exception {
        resultStatus = status;

        assertAfterManifest(new FakeRunner(), ApiException.class);
        assertThat(posted).hasSize(2);
        assertThat(posted.get(0).path("status").asString()).isEqualTo("INFRA_ERROR");
        assertThat(posted.get(1).path("status").asString()).isEqualTo("INFRA_ERROR");
        assertThat(posted.get(1).path("cause").path("code").asString()).isEqualTo("result_not_delivered");
        posted.forEach(GradingFlowTest::assertNamesTheJob);
    }

    @ParameterizedTest
    @ValueSource(ints = {502, 503, 504})
    void aTransientFailureOnTheResultIsRetriedAndOnlyTheRealResultIsAccepted(int status) throws Exception {
        resultScript.add(status);

        flow(new FakeRunner()).run();

        assertThat(posted).hasSize(2);
        assertThat(posted.stream().map(body -> body.path("cause").path("code").asString()))
                .containsOnly("wall_clock_exceeded");
        assertThat(posted.get(1)).isEqualTo(posted.get(0));
        assertThat(pauses).containsExactly(GradingFlow.RESULT_RETRY_PAUSE);
    }

    @Test
    void theRetriesOfTheResultBackOffAndThenTheInfraErrorReplacesIt() throws Exception {
        for (int i = 0; i < GradingFlow.RESULT_ATTEMPTS; i++) {
            resultScript.add(503);
        }

        assertAfterManifest(new FakeRunner(), ApiException.class);

        assertThat(posted).hasSize(GradingFlow.RESULT_ATTEMPTS + 1);
        assertThat(posted.subList(0, GradingFlow.RESULT_ATTEMPTS))
                .allSatisfy(body -> assertThat(body.path("cause").path("code").asString())
                        .isEqualTo("wall_clock_exceeded"));
        assertThat(posted.get(GradingFlow.RESULT_ATTEMPTS).path("cause").path("code").asString())
                .isEqualTo("result_not_delivered");
        assertThat(pauses).containsExactly(Duration.ofSeconds(2), Duration.ofSeconds(4), Duration.ofSeconds(8));
    }

    @ParameterizedTest
    @ValueSource(ints = {400, 409, 413, 500})
    void aDefinitiveRejectionOfTheResultIsNotRetried(int status) throws Exception {
        resultStatus = status;

        assertAfterManifest(new FakeRunner(), ApiException.class);

        assertThat(posted).hasSize(status == 409 ? 1 : 2);
        assertThat(pauses).isEmpty();
    }

    @Test
    void theRetryOfTheResultWaitsAtLeastWhatRetryAfterAsksAndNoMoreThanTheCap() throws Exception {
        resultRetryAfter = "10";
        resultScript.add(503);
        flow(new FakeRunner()).run();
        assertThat(pauses).containsExactly(Duration.ofSeconds(10));

        pauses.clear();
        resultRetryAfter = "3600";
        resultScript.add(503);
        flow(new FakeRunner()).run();
        assertThat(pauses).containsExactly(GradingFlow.RESULT_RETRY_MAX_PAUSE);

        pauses.clear();
        resultRetryAfter = "Wed, 21 Oct 2026 07:28:00 GMT";
        resultScript.add(503);
        flow(new FakeRunner()).run();
        assertThat(pauses).containsExactly(GradingFlow.RESULT_RETRY_PAUSE);
    }

    @Test
    void aResultPostThatStallsIsCutAtTheDeadlineAndRetried() throws Exception {
        resultStalls.set(1);
        GradingFlow flow = new GradingFlow(api(), new FakeRunner(), workDir, pauses::add, Duration.ofMillis(300));

        flow.run();

        // The first post was held for 2 s; it only gets a second one if the 300 ms deadline reached the call.
        assertThat(posted).hasSize(2);
        assertThat(pauses).containsExactly(GradingFlow.RESULT_RETRY_PAUSE);
    }

    @Test
    void theWholeRetryWindowOfTheResultStaysInsideTheRunningWatchdogMargin() {
        // The api times a RUNNING job out at its timeout plus 120 s; leave room for the rest.
        Duration worst = GradingFlow.RESULT_ATTEMPT_DEADLINE.multipliedBy(GradingFlow.RESULT_ATTEMPTS);
        Duration backoff = GradingFlow.RESULT_RETRY_PAUSE;
        for (int retry = 1; retry < GradingFlow.RESULT_ATTEMPTS; retry++) {
            worst = worst.plus(backoff.compareTo(GradingFlow.RESULT_RETRY_MAX_PAUSE) > 0
                    ? GradingFlow.RESULT_RETRY_MAX_PAUSE : backoff);
            backoff = backoff.multipliedBy(2);
        }
        assertThat(worst).isLessThanOrEqualTo(Duration.ofSeconds(90));
    }

    @Test
    void whenTheFallbackFailsTooTheOriginalFailureIsTheCauseAndTheOtherIsSuppressed() {
        sourceStatus = 404;
        resultStatus = 500;

        assertThatThrownBy(() -> flow(new FakeRunner()).run())
                .isInstanceOfSatisfying(GradingFlowException.class,
                        e -> assertThat(e.stage()).isEqualTo(GradingFlowException.Stage.AFTER_MANIFEST))
                .hasCauseInstanceOf(ApiException.class)
                .satisfies(e -> assertThat(e.getSuppressed()).singleElement().isInstanceOf(ApiException.class));
        assertThat(posted).hasSize(1);
    }

    private void assertInfraError(String code) {
        assertThat(posted).hasSize(1);
        JsonNode body = posted.get(0);
        assertThat(body.path("status").asString()).isEqualTo("INFRA_ERROR");
        assertThat(body.path("cause").path("code").asString()).isEqualTo(code);
        assertThat(body.path("cause").path("detail").asString()).isNotBlank();
        assertNamesTheJob(body);
    }

    // The api answers 400 when job_id is missing, is not a string or is not the id of the route.
    private static void assertNamesTheJob(JsonNode body) {
        assertThat(body.path("job_id").isString()).isTrue();
        assertThat(body.path("job_id").asString()).isEqualTo("42");
    }

    private void assertAfterManifest(ContainerRunner runner, Class<? extends Exception> cause) throws IOException {
        assertThatThrownBy(() -> flow(runner).run())
                .isInstanceOfSatisfying(GradingFlowException.class,
                        e -> assertThat(e.stage()).isEqualTo(GradingFlowException.Stage.AFTER_MANIFEST))
                .hasCauseInstanceOf(cause);
        assertThat(leftovers()).isZero();
    }

    private static List<String> tarNames(byte[] tar) throws IOException {
        List<String> names = new ArrayList<>();
        try (TarArchiveInputStream in = new TarArchiveInputStream(new ByteArrayInputStream(tar))) {
            for (TarArchiveEntry entry = in.getNextEntry(); entry != null; entry = in.getNextEntry()) {
                if (entry.isFile()) {
                    names.add(entry.getName());
                }
            }
        }
        return names;
    }

    @ParameterizedTest
    @ValueSource(strings = {"SANDBOX_JOB_ALREADY_CLAIMED", "SANDBOX_STALE_CLAIM"})
    void aManifestConflictWithNonReadyCodeFailsImmediatelyWithoutRetriesOrFallback(String problemCode)
            throws Exception {
        manifestStatus = 409;
        manifestBody = "{\"code\":\"" + problemCode + "\"}";
        FakeRunner runner = new FakeRunner();

        assertThatThrownBy(() -> flow(runner).run())
                .isInstanceOfSatisfying(GradingFlowException.class,
                        e -> assertThat(e.stage()).isEqualTo(GradingFlowException.Stage.MANIFEST))
                .hasCauseInstanceOf(ApiException.class);
        assertThat(requests).containsExactly("GET /grading-jobs/42/manifest");
        assertThat(pauses).isEmpty();
        assertThat(posted).isEmpty();
    }

    @Test
    void aManifestWithJobIdMismatchPublishesAnInfraErrorToConfiguredJob() throws Exception {
        manifestBody = MANIFEST.replace("\"job_id\": \"42\"", "\"job_id\": \"999\"");
        FakeRunner runner = new FakeRunner();

        assertAfterManifest(runner, ApiException.class);
        assertThat(requests).containsExactly("GET /grading-jobs/42/manifest", "POST /grading-jobs/42/result");
        assertThat(runner.jobs).isEmpty();
        assertInfraError("manifest_rejected");
        assertThat(posted.get(0).path("job_id").asString()).isEqualTo("42");
    }

    @Test
    void aResultRejectedWithJobMismatchAttemptsFallbackAndSuppressesSecondFailureIfRejected() throws Exception {
        resultStatus = 400;
        resultProblem = "{\"code\":\"SANDBOX_RESULT_JOB_MISMATCH\"}";

        assertThatThrownBy(() -> flow(new FakeRunner()).run())
                .isInstanceOfSatisfying(GradingFlowException.class, e -> {
                    assertThat(e.stage()).isEqualTo(GradingFlowException.Stage.AFTER_MANIFEST);
                    assertThat(e.getMessage()).contains("INFRA_ERROR not delivered");
                    assertThat(e.getSuppressed()).hasSize(1);
                    assertThat(e.getSuppressed()[0]).isInstanceOf(ApiException.class);
                });

        assertThat(posted).hasSize(2);
        assertThat(posted.get(0).path("cause").path("code").asString()).isEqualTo("wall_clock_exceeded");
        assertThat(posted.get(1).path("cause").path("code").asString()).isEqualTo("result_not_delivered");
    }

    @Test
    void perComponentManifestRunsOneContainerPerComponentWithItsOwnSlicedArchivesAndMergesTheResult()
            throws Exception {
        manifestBody = MANIFEST_V3;
        sourceTar = tar("owner-repo-0123abc/backend/api-a/src/A.java", "class A {}", "owner-repo-0123abc/backend/web-ui/src/A.java", "class A {}");
        testsTar = tar(TESTS_WRAPPER + "tests/api-a/ej4/BasicTest.java", "class BasicTest {}",
                TESTS_WRAPPER + "tests/web-ui/ej4/WebTest.java", "class WebTest {}");
        FakeRunner runner = new FakeRunner();
        // Neither outcome is an infra failure, so both components run and the job still ends COMPLETED.
        runner.outcomes.add(new RunnerOutcome.OomKilled());
        runner.outcomes.add(new RunnerOutcome.OomKilled());

        flow(runner).run();

        assertThat(runner.jobs).hasSize(2);
        assertThat(runner.jobs.get(0).image()).endsWith("a".repeat(64));
        assertThat(runner.jobs.get(1).image()).endsWith("b".repeat(64));
        assertThat(runner.inputsSeen).containsExactly(true, true);
        assertThat(tarNames(runner.stdins.get(0))).containsExactly("ej4/BasicTest.java");
        assertThat(tarNames(runner.stdins.get(1))).containsExactly("ej4/WebTest.java");

        assertThat(posted).singleElement().satisfies(body -> {
            assertThat(body.path("schema_version").asInt()).isEqualTo(3);
            assertThat(body.path("status").asString()).isEqualTo("COMPLETED");
            assertThat(body.path("compilation").path("status").asString()).isEqualTo("FAILED");
            assertThat(body.path("components")).hasSize(2);
            assertThat(body.path("components").get(0).path("component_id").asString()).isEqualTo("api-a");
            assertThat(body.path("components").get(0).path("status").asString()).isEqualTo("OOM");
            assertThat(body.path("components").get(1).path("component_id").asString()).isEqualTo("web-ui");
            assertThat(body.path("components").get(1).path("status").asString()).isEqualTo("OOM");
            assertThat(body.path("evidence").path("stdout").asString())
                    .contains("=== api-a ===").contains("=== web-ui ===");
        }).satisfies(GradingFlowTest::assertNamesTheJob);
        assertThat(leftovers()).isZero();
    }

    @Test
    void anInfraErrorOnOneComponentStopsTheRestAndPublishesAWholeJobInfraError() throws Exception {
        manifestBody = MANIFEST_V3;
        sourceTar = tar("owner-repo-0123abc/backend/api-a/src/A.java", "class A {}", "owner-repo-0123abc/backend/web-ui/src/A.java", "class A {}");
        testsTar = tar(TESTS_WRAPPER + "tests/api-a/ej4/BasicTest.java", "class BasicTest {}",
                TESTS_WRAPPER + "tests/web-ui/ej4/WebTest.java", "class WebTest {}");
        FakeRunner runner = new FakeRunner();
        runner.failure = new RunException("daemon is down");
        runner.failOnCall = 1;

        assertThatThrownBy(() -> flow(runner).run())
                .isInstanceOfSatisfying(GradingFlowException.class, e -> {
                    assertThat(e.stage()).isEqualTo(GradingFlowException.Stage.AFTER_MANIFEST);
                    assertThat(e.getMessage()).contains("INFRA_ERROR sent")
                            .contains("a component failed: [api-a]");
                });

        // The second component's container never starts: its own failure already dooms the whole job.
        assertThat(runner.jobs).hasSize(1);
        assertThat(posted).singleElement().satisfies(body -> {
            assertThat(body.path("status").asString()).isEqualTo("INFRA_ERROR");
            assertThat(body.path("cause").path("code").asString()).isEqualTo("runner_unavailable");
            assertThat(body.path("cause").path("detail").asString()).isEqualTo("component 'api-a': daemon is down");
            assertThat(body.has("schema_version")).isFalse();
            assertThat(body.has("components")).isFalse();
        }).satisfies(GradingFlowTest::assertNamesTheJob);
        assertThat(leftovers()).isZero();
    }

    @Test
    void perComponentWithOneCompletedAndOneFailedCompilationDoesNotMixSuitesAndKeepsRootOk() throws Exception {
        manifestBody = MANIFEST_V3;
        sourceTar = tar("owner-repo-0123abc/backend/api-a/src/A.java", "class A {}", "owner-repo-0123abc/backend/web-ui/src/A.java", "class A {}");
        testsTar = tar(TESTS_WRAPPER + "tests/api-a/ej4/BasicTest.java", "class BasicTest {}",
                TESTS_WRAPPER + "tests/web-ui/ej4/WebTest.java", "class WebTest {}");
        FakeRunner runner = new FakeRunner();
        // Component 1 (api-a) exits 0 and writes a real results.json with OK compilation
        runner.outcomes.add(new RunnerOutcome.Exited(0));
        // Component 2 (web-ui) exits 0 and writes a results.json with FAILED compilation (no suites)
        runner.outcomes.add(new RunnerOutcome.Exited(0));

        String resultsJson1 = """
                {
                  "schema": "sandbox.runner.results/v1",
                  "compilation": {"status": "OK"},
                  "suites": [
                    {"id": "a-basic", "status": "COMPLETED", "discovered": [{"class_name": "ej4.BasicTest", "method_name": "suma"}]}
                  ],
                  "invocations": [
                    {"suite": "a-basic", "class_name": "ej4.BasicTest", "method_name": "suma", "tags": [], "status": "PASSED"}
                  ]
                }
                """;

        String resultsJson2 = """
                {
                  "schema": "sandbox.runner.results/v1",
                  "compilation": {"status": "FAILED", "reason": "rejected"},
                  "suites": [],
                  "invocations": []
                }
                """;

        runner.onRun = (job, callIndex) -> {
            try {
                if (callIndex == 1) {
                    Files.writeString(job.outputDir().resolve("results.json"), resultsJson1, StandardCharsets.UTF_8);
                } else if (callIndex == 2) {
                    Files.writeString(job.outputDir().resolve("results.json"), resultsJson2, StandardCharsets.UTF_8);
                }
            } catch (IOException e) {
                throw new java.io.UncheckedIOException(e);
            }
        };

        flow(runner).run();

        assertThat(runner.jobs).hasSize(2);
        assertThat(posted).singleElement().satisfies(body -> {
            assertThat(body.path("schema_version").asInt()).isEqualTo(3);
            assertThat(body.path("status").asString()).isEqualTo("COMPLETED");
            assertThat(body.path("compilation").path("status").asString()).isEqualTo("OK");
            assertThat(body.path("components")).hasSize(2);
            assertThat(body.path("components").get(0).path("component_id").asString()).isEqualTo("api-a");
            assertThat(body.path("components").get(0).path("status").asString()).isEqualTo("COMPLETED");
            assertThat(body.path("components").get(0).path("compilation").path("status").asString()).isEqualTo("OK");
            assertThat(body.path("components").get(1).path("component_id").asString()).isEqualTo("web-ui");
            assertThat(body.path("components").get(1).path("status").asString()).isEqualTo("COMPLETED");
            assertThat(body.path("components").get(1).path("compilation").path("status").asString()).isEqualTo("FAILED");

            assertThat(body.path("suites")).hasSize(1);
            assertThat(body.path("suites").get(0).path("id").asString()).isEqualTo("a-basic");
            assertThat(body.path("suites").get(0).path("component_id").asString()).isEqualTo("api-a");
            assertThat(body.path("tests")).hasSize(1);
            assertThat(body.path("tests").get(0).path("suite").asString()).isEqualTo("a-basic");
        }).satisfies(GradingFlowTest::assertNamesTheJob);
        assertThat(leftovers()).isZero();
    }

    @Test
    void perComponentTimedOutOutcomePublishesInfraErrorAndAbortsRemainingComponents() throws Exception {
        manifestBody = MANIFEST_V3;
        sourceTar = tar("owner-repo-0123abc/backend/api-a/src/A.java", "class A {}", "owner-repo-0123abc/backend/web-ui/src/A.java", "class A {}");
        testsTar = tar(TESTS_WRAPPER + "tests/api-a/ej4/BasicTest.java", "class BasicTest {}",
                TESTS_WRAPPER + "tests/web-ui/ej4/WebTest.java", "class WebTest {}");
        FakeRunner runner = new FakeRunner();
        runner.outcomes.add(new RunnerOutcome.TimedOut());
        runner.outcomes.add(new RunnerOutcome.OomKilled());

        assertThatThrownBy(() -> flow(runner).run())
                .isInstanceOfSatisfying(GradingFlowException.class, e -> {
                    assertThat(e.stage()).isEqualTo(GradingFlowException.Stage.AFTER_MANIFEST);
                    assertThat(e.getMessage()).contains("INFRA_ERROR sent")
                            .contains("a component failed: [api-a]");
                });

        assertThat(runner.jobs).hasSize(1);
        assertThat(posted).singleElement().satisfies(body -> {
            assertThat(body.path("status").asString()).isEqualTo("INFRA_ERROR");
            assertThat(body.path("cause").path("code").asString()).isEqualTo("wall_clock_exceeded");
            assertThat(body.has("schema_version")).isFalse();
            assertThat(body.has("components")).isFalse();
        }).satisfies(GradingFlowTest::assertNamesTheJob);
        assertThat(leftovers()).isZero();
    }

    @Test
    void perComponentNoHiddenTestsSkipsContainerAndMarksCompilationFailedWithoutAbortingJob() throws Exception {
        manifestBody = MANIFEST_V3;
        sourceTar = tar("owner-repo-0123abc/backend/api-a/src/A.java", "class A {}",
                "owner-repo-0123abc/backend/web-ui/src/A.java", "class A {}");
        // api-a has tests under its tests_root; web-ui has NO files under its tests_root (tests/web-ui)
        testsTar = tar(TESTS_WRAPPER + "tests/api-a/ej4/BasicTest.java", "class BasicTest {}");
        FakeRunner runner = new FakeRunner();
        runner.outcomes.add(new RunnerOutcome.Exited(0));

        String resultsJson1 = """
                {
                  "schema": "sandbox.runner.results/v1",
                  "compilation": {"status": "OK"},
                  "suites": [
                    {"id": "a-basic", "status": "COMPLETED", "discovered": [{"class_name": "ej4.BasicTest", "method_name": "suma"}]}
                  ],
                  "invocations": [
                    {"suite": "a-basic", "class_name": "ej4.BasicTest", "method_name": "suma", "tags": [], "status": "PASSED"}
                  ]
                }
                """;

        runner.onRun = (job, callIndex) -> {
            try {
                Files.writeString(job.outputDir().resolve("results.json"), resultsJson1, StandardCharsets.UTF_8);
            } catch (IOException e) {
                throw new java.io.UncheckedIOException(e);
            }
        };

        flow(runner).run();

        // web-ui container was never run: runner was invoked only once (for api-a)
        assertThat(runner.jobs).hasSize(1);
        assertThat(posted).singleElement().satisfies(body -> {
            assertThat(body.path("schema_version").asInt()).isEqualTo(3);
            assertThat(body.path("status").asString()).isEqualTo("COMPLETED");
            assertThat(body.path("compilation").path("status").asString()).isEqualTo("OK");
            assertThat(body.path("components")).hasSize(2);
            assertThat(body.path("components").get(0).path("component_id").asString()).isEqualTo("api-a");
            assertThat(body.path("components").get(0).path("status").asString()).isEqualTo("COMPLETED");
            assertThat(body.path("components").get(0).path("compilation").path("status").asString()).isEqualTo("OK");
            assertThat(body.path("components").get(1).path("component_id").asString()).isEqualTo("web-ui");
            assertThat(body.path("components").get(1).path("status").asString()).isEqualTo("COMPLETED");
            assertThat(body.path("components").get(1).path("compilation").path("status").asString()).isEqualTo("FAILED");
            assertThat(body.path("components").get(1).path("compilation").path("reason").asString()).isEqualTo("no_hidden_tests");

            assertThat(body.path("suites")).hasSize(1);
            assertThat(body.path("suites").get(0).path("id").asString()).isEqualTo("a-basic");
            assertThat(body.path("suites").get(0).path("component_id").asString()).isEqualTo("api-a");
            assertThat(body.path("tests")).hasSize(1);
            assertThat(body.path("tests").get(0).path("suite").asString()).isEqualTo("a-basic");
        }).satisfies(GradingFlowTest::assertNamesTheJob);
        assertThat(leftovers()).isZero();
    }

    @Test
    void perComponentSelectedWithoutSuitesSkipsContainerAndMarksCompilationFailed() throws Exception {
        manifestBody = """
                {
                  "schema_version": 3,
                  "job_id": "42",
                  "material": {"source": "/grading-jobs/42/source.tar", "tests": "/grading-jobs/42/tests.tar",
                               "tests_path": "template/tests/generated"},
                  "overlay": "TESTS_OVERRIDE_SOURCE",
                  "components": [
                    {"component_id": "api-a", "source_root": "backend/api-a", "tests_root": "tests/api-a",
                     "depends_on": [],
                     "runner": {"image": "ghcr.io/org/runner-java21-junit@sha256:%1$s", "kind": "junit",
                                "limits": {"cpus": 2, "memory_mb": 2048, "pids": 512, "timeout_sec": 120,
                                           "max_result_bytes": 1048576}}},
                    {"component_id": "web-ui", "source_root": "backend/web-ui", "tests_root": "tests/web-ui",
                     "depends_on": [],
                     "runner": {"image": "ghcr.io/org/runner-java21-junit@sha256:%2$s", "kind": "junit",
                                "limits": {"cpus": 2, "memory_mb": 2048, "pids": 512, "timeout_sec": 120,
                                           "max_result_bytes": 1048576}}}
                  ],
                  "selected_components": ["api-a", "web-ui"],
                  "suites": [
                    {"id": "a-basic", "component_id": "api-a", "classes": ["ej4.BasicTest"], "methods": ["suma"],
                     "timeout_seconds": 120}
                  ],
                  "result": "/grading-jobs/42/result"
                }
                """.formatted("a".repeat(64), "b".repeat(64));
        sourceTar = tar("owner-repo-0123abc/backend/api-a/src/A.java", "class A {}",
                "owner-repo-0123abc/backend/web-ui/src/A.java", "class A {}");
        testsTar = tar(TESTS_WRAPPER + "tests/api-a/ej4/BasicTest.java", "class BasicTest {}");
        FakeRunner runner = new FakeRunner();
        runner.outcomes.add(new RunnerOutcome.Exited(0));

        String resultsJson1 = """
                {
                  "schema": "sandbox.runner.results/v1",
                  "compilation": {"status": "OK"},
                  "suites": [
                    {"id": "a-basic", "status": "COMPLETED", "discovered": [{"class_name": "ej4.BasicTest", "method_name": "suma"}]}
                  ],
                  "invocations": [
                    {"suite": "a-basic", "class_name": "ej4.BasicTest", "method_name": "suma", "tags": [], "status": "PASSED"}
                  ]
                }
                """;

        runner.onRun = (job, callIndex) -> {
            try {
                Files.writeString(job.outputDir().resolve("results.json"), resultsJson1, StandardCharsets.UTF_8);
            } catch (IOException e) {
                throw new java.io.UncheckedIOException(e);
            }
        };

        flow(runner).run();

        // web-ui container was never run: runner was invoked only once (for api-a)
        assertThat(runner.jobs).hasSize(1);
        assertThat(posted).singleElement().satisfies(body -> {
            assertThat(body.path("schema_version").asInt()).isEqualTo(3);
            assertThat(body.path("status").asString()).isEqualTo("COMPLETED");
            assertThat(body.path("compilation").path("status").asString()).isEqualTo("OK");
            assertThat(body.path("components")).hasSize(2);
            assertThat(body.path("components").get(0).path("component_id").asString()).isEqualTo("api-a");
            assertThat(body.path("components").get(0).path("status").asString()).isEqualTo("COMPLETED");
            assertThat(body.path("components").get(0).path("compilation").path("status").asString()).isEqualTo("OK");
            assertThat(body.path("components").get(1).path("component_id").asString()).isEqualTo("web-ui");
            assertThat(body.path("components").get(1).path("status").asString()).isEqualTo("COMPLETED");
            assertThat(body.path("components").get(1).path("compilation").path("status").asString()).isEqualTo("FAILED");
            assertThat(body.path("components").get(1).path("compilation").path("reason").asString()).isEqualTo("no_hidden_tests");

            assertThat(body.path("suites")).hasSize(1);
            assertThat(body.path("suites").get(0).path("id").asString()).isEqualTo("a-basic");
            assertThat(body.path("suites").get(0).path("component_id").asString()).isEqualTo("api-a");
            assertThat(body.path("tests")).hasSize(1);
            assertThat(body.path("tests").get(0).path("suite").asString()).isEqualTo("a-basic");
        }).satisfies(GradingFlowTest::assertNamesTheJob);
        assertThat(leftovers()).isZero();
    }

    @Test
    void perComponentMixedJunitAndVitestRunsEachWithItsOwnSuites() throws Exception {
        manifestBody = """
                {
                  "schema_version": 3,
                  "job_id": "42",
                  "material": {"source": "/grading-jobs/42/source.tar", "tests": "/grading-jobs/42/tests.tar",
                               "tests_path": "template/tests/generated"},
                  "overlay": "TESTS_OVERRIDE_SOURCE",
                  "components": [
                    {"component_id": "api-a", "source_root": "backend/api-a", "tests_root": "tests/api-a",
                     "depends_on": [],
                     "runner": {"image": "ghcr.io/org/runner-java21-junit@sha256:%1$s", "kind": "junit",
                                "limits": {"cpus": 2, "memory_mb": 2048, "pids": 512, "timeout_sec": 120,
                                           "max_result_bytes": 1048576}}},
                    {"component_id": "web-ui", "source_root": "backend/web-ui", "tests_root": "tests/web-ui",
                     "depends_on": [],
                     "runner": {"image": "ghcr.io/org/runner-vitest@sha256:%2$s", "kind": "vitest",
                                "limits": {"cpus": 2, "memory_mb": 2048, "pids": 512, "timeout_sec": 120,
                                           "max_result_bytes": 1048576}}}
                  ],
                  "selected_components": ["api-a", "web-ui"],
                  "suites": [
                    {"id": "a-basic", "component_id": "api-a", "classes": ["ej4.BasicTest"], "methods": ["suma"],
                     "timeout_seconds": 120},
                    {"id": "ui-basic", "component_id": "web-ui", "classes": ["src/app.test.ts"], "methods": [],
                     "timeout_seconds": 120}
                  ],
                  "result": "/grading-jobs/42/result"
                }
                """.formatted("a".repeat(64), "b".repeat(64));

        sourceTar = tar("owner-repo-0123abc/backend/api-a/src/A.java", "class A {}",
                "owner-repo-0123abc/backend/web-ui/src/app.ts", "console.log('hi');");
        testsTar = tar(TESTS_WRAPPER + "tests/api-a/ej4/BasicTest.java", "class BasicTest {}",
                TESTS_WRAPPER + "tests/web-ui/src/app.test.ts", "test('ui', () => {});");

        String junitResultsJson = """
                {
                  "schema": "sandbox.runner.results/v1",
                  "compilation": {"status": "OK"},
                  "suites": [
                    {"id": "a-basic", "status": "COMPLETED", "discovered": [{"class_name": "ej4.BasicTest", "method_name": "suma"}]}
                  ],
                  "invocations": [
                    {"suite": "a-basic", "class_name": "ej4.BasicTest", "method_name": "suma", "tags": [], "status": "PASSED"}
                  ]
                }
                """;

        FakeRunner runner = new FakeRunner();
        runner.outcome = new RunnerOutcome.Exited(0);
        runner.onRun = (job, callIndex) -> {
            try {
                Files.writeString(job.outputDir().resolve("results.json"), junitResultsJson, StandardCharsets.UTF_8);
            } catch (IOException e) {
                throw new java.io.UncheckedIOException(e);
            }
        };

        runner.onRunSupervised = (job, stdin) -> {
            int firstLine = 0;
            while (stdin[firstLine] != '\n') {
                firstLine++;
            }
            int secondLine = firstLine + 1;
            while (stdin[secondLine] != '\n') {
                secondLine++;
            }
            int scriptLen = Integer.parseInt(new String(stdin, firstLine + 1, secondLine - firstLine - 1,
                    StandardCharsets.US_ASCII));
            byte[] bundleTar = Arrays.copyOfRange(stdin, secondLine + 1 + scriptLen, stdin.length);
            try {
                List<String> bundleFiles = tarNames(bundleTar);
                assertThat(bundleFiles).contains("src/app.ts", "src/app.test.ts")
                        .doesNotContain("app.ts")
                        .doesNotContain("backend/web-ui/src/app.ts");
            } catch (IOException e) {
                throw new java.io.UncheckedIOException(e);
            }
            String nonce = new String(stdin, 0, firstLine, StandardCharsets.US_ASCII);
            String xml = SupervisedFixtures.junit(SupervisedFixtures.testcase("src/app.test.ts", "renders", ""));
            String envelope = SupervisedFixtures.envelope(nonce, "FINISHED", 0, xml, "vitest out", "vitest err");
            return new RunnerRun(new RunnerOutcome.Exited(0), new Evidence(envelope, "", false));
        };

        flow(runner).run();

        assertThat(runner.jobs).hasSize(1);
        assertThat(runner.supervisedJobs).hasSize(1);

        assertThat(posted).singleElement().satisfies(body -> {
            assertThat(body.path("schema_version").asInt()).isEqualTo(3);
            assertThat(body.path("status").asString()).isEqualTo("COMPLETED");
            assertThat(body.path("components")).hasSize(2);

            assertThat(body.path("components").get(0).path("component_id").asString()).isEqualTo("api-a");
            assertThat(body.path("components").get(0).path("status").asString()).isEqualTo("COMPLETED");

            assertThat(body.path("components").get(1).path("component_id").asString()).isEqualTo("web-ui");
            assertThat(body.path("components").get(1).path("status").asString()).isEqualTo("COMPLETED");

            assertThat(body.path("suites")).hasSize(2);
            assertThat(body.path("suites").get(0).path("id").asString()).isEqualTo("a-basic");
            assertThat(body.path("suites").get(0).path("component_id").asString()).isEqualTo("api-a");

            assertThat(body.path("suites").get(1).path("id").asString()).isEqualTo("ui-basic");
            assertThat(body.path("suites").get(1).path("component_id").asString()).isEqualTo("web-ui");

            assertThat(body.path("tests")).hasSize(2);
            assertThat(body.path("tests").get(0).path("suite").asString()).isEqualTo("a-basic");
            assertThat(body.path("tests").get(1).path("suite").asString()).isEqualTo("ui-basic");
        }).satisfies(GradingFlowTest::assertNamesTheJob);
        assertThat(leftovers()).isZero();
    }

    @Test
    void perComponentVitestFrontendGetsItsStylesDataAndHiddenTestsInTheBundle() throws Exception {
        manifestBody = """
                {
                  "schema_version": 3,
                  "job_id": "42",
                  "material": {"source": "/grading-jobs/42/source.tar", "tests": "/grading-jobs/42/tests.tar",
                               "tests_path": "template/tests/generated"},
                  "overlay": "TESTS_OVERRIDE_SOURCE",
                  "components": [
                    {"component_id": "web", "source_root": "frontend", "tests_root": "tests/components/web",
                     "depends_on": [],
                     "runner": {"image": "ghcr.io/org/runner-vitest@sha256:%1$s", "kind": "vitest",
                                "limits": {"cpus": 1, "memory_mb": 512, "pids": 256, "timeout_sec": 60,
                                           "max_result_bytes": 1048576}}}
                  ],
                  "selected_components": ["web"],
                  "suites": [
                    {"id": "web-basic", "component_id": "web", "classes": ["tests/hidden/main.test.js"],
                     "methods": [], "timeout_seconds": 60}
                  ],
                  "result": "/grading-jobs/42/result"
                }
                """.formatted("b".repeat(64));
        sourceTar = tar("owner-repo-0123abc/frontend/src/main.js", "import './app.css'; export const a = 1;",
                "owner-repo-0123abc/frontend/src/app.css", ".app {}",
                "owner-repo-0123abc/frontend/src/data.json", "{}",
                "owner-repo-0123abc/frontend/package.json", "{}",
                "owner-repo-0123abc/backend/src/A.java", "class A {}");
        testsTar = tar(TESTS_WRAPPER + "tests/components/web/tests/hidden/main.test.js", "test('ui', () => {});");
        FakeRunner runner = new FakeRunner();
        List<String> bundled = new java.util.ArrayList<>();
        runner.onRunSupervised = (job, stdin) -> {
            int firstLine = 0;
            while (stdin[firstLine] != '\n') {
                firstLine++;
            }
            int secondLine = firstLine + 1;
            while (stdin[secondLine] != '\n') {
                secondLine++;
            }
            int scriptLen = Integer.parseInt(new String(stdin, firstLine + 1, secondLine - firstLine - 1,
                    StandardCharsets.US_ASCII));
            try {
                bundled.addAll(tarNames(Arrays.copyOfRange(stdin, secondLine + 1 + scriptLen, stdin.length)));
            } catch (IOException e) {
                throw new java.io.UncheckedIOException(e);
            }
            String nonce = new String(stdin, 0, firstLine, StandardCharsets.US_ASCII);
            String xml = SupervisedFixtures.junit(
                    SupervisedFixtures.testcase("tests/hidden/main.test.js", "ui", ""));
            String envelope = SupervisedFixtures.envelope(nonce, "FINISHED", 0, xml, "vitest out", "");
            return new RunnerRun(new RunnerOutcome.Exited(0), new Evidence(envelope, "", false));
        };

        flow(runner).run();

        assertThat(runner.jobs).isEmpty();
        assertThat(runner.supervisedJobs).hasSize(1);
        assertThat(bundled).containsExactlyInAnyOrder("src/main.js", "src/app.css", "src/data.json",
                "tests/hidden/main.test.js");
        assertThat(posted).singleElement().satisfies(body -> {
            assertThat(body.path("status").asString()).isEqualTo("COMPLETED");
            assertThat(body.path("components").get(0).path("component_id").asString()).isEqualTo("web");
            assertThat(body.path("components").get(0).path("status").asString()).isEqualTo("COMPLETED");
            assertThat(body.path("tests")).singleElement()
                    .satisfies(test -> assertThat(test.path("suite").asString()).isEqualTo("web-basic"));
        });
        assertThat(leftovers()).isZero();
    }

    @Test
    void gradeComponentJunitReturnsNoHiddenTestsWhenOwnSpecIsNull() throws Exception {
        ManifestComponentSpec spec = new ManifestComponentSpec("api-a", "backend/api-a", "tests/api-a",
                List.of(), new ManifestRunner("image", new RunnerLimits(1, 512, 128, 30), 1048576, OptionalLong.empty()));
        ComponentSuites suites = new ComponentSuites(Map.of("s1", "api-a"), null, List.of());
        GradingFlow flow = flow(new FakeRunner());

        AgentResult result = flow.gradeComponentJunit(null, spec, new byte[0], new byte[0], suites);

        assertThat(result.status()).isEqualTo(JobStatus.COMPLETED);
        assertThat(result.scoring().compilation().status()).isEqualTo(CompilationState.FAILED);
        assertThat(result.scoring().compilation().reason()).isEqualTo("no_hidden_tests");
        assertThat(result.evidence().stderr()).contains("component 'api-a' has no hidden tests to run: no JUnit suite mapped to this component");
    }

    @Test
    void perComponentJunitWithStudentSuitesJsonInSubfolderPreservesWrapperAndDoesNotCollide() throws Exception {
        manifestBody = MANIFEST_V3;
        sourceTar = tar(
                "owner-repo-0123abc/backend/api-a/suites.json", "{\"student\": \"custom\"}",
                "owner-repo-0123abc/backend/api-a/src/A.java", "class A {}",
                "owner-repo-0123abc/backend/web-ui/src/A.java", "class A {}");
        testsTar = tar(
                TESTS_WRAPPER + "tests/api-a/ej4/BasicTest.java", "class BasicTest {}",
                TESTS_WRAPPER + "tests/web-ui/ej4/WebTest.java", "class WebTest {}");

        String junitResultsJson = """
                {
                  "schema": "sandbox.runner.results/v1",
                  "compilation": {"status": "OK"},
                  "suites": [
                    {"id": "a-basic", "status": "COMPLETED", "discovered": [{"class_name": "ej4.BasicTest", "method_name": "suma"}]}
                  ],
                  "invocations": [
                    {"suite": "a-basic", "class_name": "ej4.BasicTest", "method_name": "suma", "tags": [], "status": "PASSED"}
                  ]
                }
                """;

        FakeRunner runner = new FakeRunner();
        runner.outcome = new RunnerOutcome.Exited(0);
        runner.onRun = (job, callIndex) -> {
            try {
                if (callIndex == 1) {
                    assertThat(job.inputDir().resolve("suites.json")).exists();
                    assertThat(Files.readString(job.inputDir().resolve("suites.json"))).contains("a-basic");

                    Path studentSuites = job.inputDir().resolve("owner-repo-0123abc/suites.json");
                    assertThat(studentSuites).exists();
                    assertThat(Files.readString(studentSuites)).isEqualTo("{\"student\": \"custom\"}");

                    assertThat(job.inputDir().resolve("owner-repo-0123abc/src/A.java")).exists();
                }
                Files.writeString(job.outputDir().resolve("results.json"), junitResultsJson, StandardCharsets.UTF_8);
            } catch (IOException e) {
                throw new java.io.UncheckedIOException(e);
            }
        };

        flow(runner).run();

        assertThat(posted).singleElement().satisfies(body -> {
            assertThat(body.path("status").asString()).isEqualTo("COMPLETED");
            assertThat(body.path("components").get(0).path("status").asString()).isEqualTo("COMPLETED");
        });
        assertThat(leftovers()).isZero();
    }
}
