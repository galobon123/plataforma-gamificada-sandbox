package ar.edu.utn.frc.tup.p4.agent;

import static ar.edu.utn.frc.tup.p4.agent.run.SupervisedFixtures.envelope;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.p4.agent.api.GradingApi;
import ar.edu.utn.frc.tup.p4.agent.config.AgentConfig;
import ar.edu.utn.frc.tup.p4.agent.credential.BearerToken;
import ar.edu.utn.frc.tup.p4.agent.result.Evidence;
import ar.edu.utn.frc.tup.p4.agent.run.ContainerRunner;
import ar.edu.utn.frc.tup.p4.agent.run.RunException;
import ar.edu.utn.frc.tup.p4.agent.run.RunnerJob;
import ar.edu.utn.frc.tup.p4.agent.run.RunnerRun;
import ar.edu.utn.frc.tup.p4.agent.run.SupervisedJob;
import com.sun.net.httpserver.HttpServer;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import org.apache.commons.compress.archivers.tar.TarArchiveEntry;
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream;
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** The flow of a service job: the .NET web runner is selected, and a Java service job runs the Spring runner. */
@Timeout(30)
class GradingFlowWebTest {

    private static final JsonMapper PARSER = JsonMapper.builder().build();
    private static final String BASE_PATH = "/api/sandbox/public";
    private static final String JOB = BASE_PATH + "/grading-jobs/42";
    private static final String WEB_SCRIPT_MARK = "WebExercise.csproj";
    private static final String SPRING_SCRIPT_MARK = "SANDBOX_JAVA_SECONDS";
    private static final String MANIFEST = """
            {
              "schema_version": 1,
              "job_id": "42",
              "runner": {
                "image": "ghcr.io/org/dotnet10-mstest@sha256:%s",
                "kind": "%s",
                "limits": {"cpus": 1, "memory_mb": 512, "pids": 128, "timeout_sec": 60, "max_result_bytes": 1048576}
              },
              "material": {"source": "/grading-jobs/42/source.tar", "tests": "/grading-jobs/42/tests.tar",
                           "tests_path": "tests"},
              "overlay": "TESTS_OVERRIDE_SOURCE",
              "suites": [
                {"id": "api", "classes": ["Exercise.Hidden.ServiceTests"], "timeout_seconds": 30}
              ],
              "result": "/grading-jobs/42/result"
            }
            """;

    @TempDir
    Path workDir;

    private final List<JsonNode> posted = new CopyOnWriteArrayList<>();
    private final List<String> requested = new CopyOnWriteArrayList<>();
    private volatile String kind = "dotnet_web";
    private volatile String manifest = MANIFEST;
    private volatile byte[] source;
    private HttpServer server;

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", exchange -> {
            String path = exchange.getRequestURI().getPath();
            requested.add(path);
            byte[] body = new byte[0];
            int status = 200;
            if (path.equals(JOB + "/manifest")) {
                body = manifest.formatted("d".repeat(64), kind).getBytes(StandardCharsets.UTF_8);
            } else if (path.equals(JOB + "/source.tar")) {
                body = source == null ? sourceTar() : source;
            } else if (path.equals(JOB + "/tests.tar")) {
                body = testsTar();
            } else if (path.equals(JOB + "/result")) {
                posted.add(PARSER.readTree(exchange.getRequestBody().readAllBytes()));
                status = 204;
            }
            exchange.sendResponseHeaders(status, status == 204 ? -1 : body.length);
            if (status != 204) {
                exchange.getResponseBody().write(body);
            }
            exchange.close();
        });
        server.start();
    }

    // The fixtures are built when they are requested: the test sets the kind after this method ran.
    private byte[] sourceTar() throws IOException {
        return "java_web".equals(kind)
                ? tar("repo-abc/src/main/java/demo/Application.java", "package demo; class Application {}",
                        "repo-abc/src/main/resources/application.properties", "a=b")
                : tar("repo-abc/src/Exercise/Program.cs", "app", "repo-abc/src/Exercise/appsettings.json", "{}");
    }

    private byte[] testsTar() throws IOException {
        return "java_web".equals(kind)
                ? tar("repo-abc/tests/src/test/java/hidden/HiddenTest.java", "package hidden; class HiddenTest {}")
                : tar("repo-abc/tests/hidden/HiddenTests.csproj", "project",
                        "repo-abc/tests/hidden/packages.lock.json", "lock",
                        "repo-abc/tests/hidden/ServiceTests.cs", "t");
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
    }

    private static byte[] tar(String... namesAndContents) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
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
    }

    private GradingFlow flow(ContainerRunner runner) {
        AgentConfig config = new AgentConfig("42",
                URI.create("http://localhost:" + server.getAddress().getPort() + BASE_PATH));
        return new GradingFlow(GradingApi.create(config, () -> new BearerToken("token"), 1024 * 1024), runner,
                workDir, pause -> { });
    }

    /** Plays the supervisor and records what the agent sent. */
    private static final class FakeSupervised implements ContainerRunner {
        private final int toolExitCode;
        private SupervisedJob job;
        private String script;
        private Map<String, String> bundle;

        FakeSupervised(int toolExitCode) {
            this.toolExitCode = toolExitCode;
        }

        @Override
        public RunnerRun run(RunnerJob unused, byte[] stdinTar) {
            throw new AssertionError("a service job must not use the Java runner");
        }

        @Override
        public RunnerRun runSupervised(SupervisedJob supervised, byte[] stdin) throws RunException {
            job = supervised;
            int first = newline(stdin, 0);
            int second = newline(stdin, first + 1);
            String nonce = new String(stdin, 0, first, StandardCharsets.US_ASCII);
            int length = Integer.parseInt(new String(stdin, first + 1, second - first - 1, StandardCharsets.US_ASCII));
            script = new String(stdin, second + 1, length, StandardCharsets.UTF_8);
            bundle = files(Arrays.copyOfRange(stdin, second + 1 + length, stdin.length));
            return new RunnerRun(new RunnerOutcome.Exited(0),
                    new Evidence(envelope(nonce, "FINISHED", toolExitCode, null, "service log", ""), "", false));
        }

        private static int newline(byte[] bytes, int from) {
            int at = from;
            while (bytes[at] != '\n') {
                at++;
            }
            return at;
        }

        private static Map<String, String> files(byte[] tar) throws RunException {
            Map<String, String> files = new LinkedHashMap<>();
            try (TarArchiveInputStream in = new TarArchiveInputStream(new ByteArrayInputStream(tar))) {
                TarArchiveEntry entry = in.getNextEntry();
                while (entry != null) {
                    files.put(entry.getName(), new String(in.readAllBytes(), StandardCharsets.UTF_8));
                    entry = in.getNextEntry();
                }
            } catch (IOException e) {
                throw new RunException("bad bundle", e);
            }
            return files;
        }
    }

    @Test
    void aDotnetWebJobRunsTheWebScriptWithTheWebBundleAndScoresAnUnreadyService() throws Exception {
        FakeSupervised runner = new FakeSupervised(82);

        flow(runner).run();

        assertThat(runner.job.kind()).isEqualTo(SupervisedJob.RuntimeKind.DOTNET_WEB);
        assertThat(runner.script).contains(WEB_SCRIPT_MARK);
        assertThat(runner.bundle).containsKeys("src/Exercise/Program.cs", "src/Exercise/appsettings.json",
                "tests/hidden/HiddenTests.csproj");
        assertThat(posted).singleElement().satisfies(body -> {
            assertThat(body.get("status").asString()).isEqualTo("COMPLETED");
            assertThat(body.get("suites").get(0).get("status").asString()).isEqualTo("TIMEOUT");
            assertThat(body.get("evidence").get("stdout").asString()).isEqualTo("service log");
        });
    }

    @Test
    void aComposedDotnetWebJobBuildsOnlyTheComponentSourceRootAndNotTheRepositoryRoot() throws Exception {
        manifest = MANIFEST.replace("\"schema_version\": 1", "\"schema_version\": 2")
                .replace("\"timeout_seconds\": 30}", "\"timeout_seconds\": 30, \"component_id\": \"api\"}")
                .replace("\"result\": \"/grading-jobs/42/result\"", "\"result\": \"/grading-jobs/42/result\","
                        + " \"components\": [{\"component_id\": \"api\", \"source_root\": \"components/api\"},"
                        + " {\"component_id\": \"web\"}], \"selected_components\": [\"api\"]");
        source = tar("repo-abc/src/Exercise/Solution.cs", "leftover without Main",
                "repo-abc/components/api/src/Exercise/Program.cs", "app",
                "repo-abc/components/api/src/Exercise/appsettings.json", "{}",
                "repo-abc/frontend/src/index.js", "ui");
        FakeSupervised runner = new FakeSupervised(0);

        flow(runner).run();

        assertThat(runner.job.kind()).isEqualTo(SupervisedJob.RuntimeKind.DOTNET_WEB);
        assertThat(runner.bundle).containsEntry("src/Exercise/Program.cs", "app")
                .containsKeys("src/Exercise/appsettings.json", "tests/hidden/HiddenTests.csproj")
                .doesNotContainKey("src/Exercise/Solution.cs");
        assertThat(runner.bundle.keySet()).noneMatch(name -> name.startsWith("components/")
                || name.startsWith("frontend/"));
    }

    @Test
    void aComposedJobWhoseSourceRootHoldsNoFileIsRejectedInsteadOfBuildingTheRepositoryRoot() throws Exception {
        manifest = MANIFEST.replace("\"schema_version\": 1", "\"schema_version\": 2")
                .replace("\"timeout_seconds\": 30}", "\"timeout_seconds\": 30, \"component_id\": \"api\"}")
                .replace("\"result\": \"/grading-jobs/42/result\"", "\"result\": \"/grading-jobs/42/result\","
                        + " \"components\": [{\"component_id\": \"api\", \"source_root\": \"components/api\"}],"
                        + " \"selected_components\": [\"api\"]");
        source = tar("repo-abc/src/Exercise/Program.cs", "at the root, not in the component");
        FakeSupervised runner = new FakeSupervised(0);

        assertThatThrownBy(() -> flow(runner).run()).isInstanceOf(GradingFlowException.class);

        assertThat(runner.job).isNull();
        assertThat(posted).singleElement().satisfies(body -> {
            assertThat(body.get("status").asString()).isEqualTo("INFRA_ERROR");
            assertThat(body.get("cause").get("code").asString()).isEqualTo("source_archive_rejected");
        });
    }

    @Test
    void aJavaServiceJobRunsTheSpringScriptWithTheProjectBundleAndScoresACompilationFailure() throws Exception {
        kind = "java_web";
        FakeSupervised runner = new FakeSupervised(81);

        flow(runner).run();

        assertThat(runner.job.kind()).isEqualTo(SupervisedJob.RuntimeKind.SPRING);
        assertThat(runner.script).contains(SPRING_SCRIPT_MARK);
        assertThat(runner.bundle).containsKeys("src/main/java/demo/Application.java",
                "src/main/resources/application.properties", "src/test/java/hidden/HiddenTest.java");
        assertThat(posted).singleElement().satisfies(body -> {
            assertThat(body.get("status").asString()).isEqualTo("COMPLETED");
            assertThat(body.get("compilation").get("status").asString()).isEqualTo("FAILED");
        });
    }
}
