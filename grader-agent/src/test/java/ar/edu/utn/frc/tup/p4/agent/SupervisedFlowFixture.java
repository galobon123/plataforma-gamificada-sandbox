package ar.edu.utn.frc.tup.p4.agent;

import static ar.edu.utn.frc.tup.p4.agent.run.SupervisedFixtures.envelope;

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
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** The api and the container of a supervised job, played in memory for the tests of {@link GradingFlow}. */
final class SupervisedFlowFixture implements AutoCloseable {

    private static final JsonMapper PARSER = JsonMapper.builder().build();
    private static final String BASE_PATH = "/api/sandbox/public";
    private static final String JOB = BASE_PATH + "/grading-jobs/42";

    /** Result bodies the flow posted. */
    final List<JsonNode> posted = new CopyOnWriteArrayList<>();
    /** The source tarball the api serves; a test may replace it before the run. */
    volatile byte[] sourceTar;
    /** The tests tarball the api serves; a test may replace it before the run. */
    volatile byte[] testsTar;

    private final HttpServer server;

    /**
     * Starts the api of job 42.
     *
     * @param manifest the manifest it serves
     * @param source   the source tarball
     * @param tests    the tests tarball
     * @throws IOException if the server cannot start
     */
    SupervisedFlowFixture(String manifest, byte[] source, byte[] tests) throws IOException {
        this.sourceTar = source;
        this.testsTar = tests;
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", exchange -> {
            String path = exchange.getRequestURI().getPath();
            byte[] body = new byte[0];
            int status = 200;
            if (path.equals(JOB + "/manifest")) {
                body = manifest.getBytes(StandardCharsets.UTF_8);
            } else if (path.equals(JOB + "/source.tar")) {
                body = sourceTar;
            } else if (path.equals(JOB + "/tests.tar")) {
                body = testsTar;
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

    /**
     * The flow of job 42 against this api.
     *
     * @param runner  the container
     * @param workDir the folder of the agent
     * @return the flow
     */
    GradingFlow flow(ContainerRunner runner, Path workDir) {
        AgentConfig config = new AgentConfig("42",
                URI.create("http://localhost:" + server.getAddress().getPort() + BASE_PATH));
        return new GradingFlow(GradingApi.create(config, () -> new BearerToken("token"), 1024 * 1024), runner,
                workDir, pause -> { });
    }

    @Override
    public void close() {
        server.stop(0);
    }

    /**
     * A tar with the given files.
     *
     * @param namesAndContents name, content, name, content...
     * @return the tar
     */
    static byte[] tar(String... namesAndContents) {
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

    /** Plays the supervisor: remembers what it was given on stdin and answers with an envelope for that nonce. */
    static final class FakeSupervised implements ContainerRunner {
        private final String result;
        private final Integer toolExitCode;
        private final String xml;
        SupervisedJob job;
        String nonce;
        String script;
        Map<String, String> bundle;

        /**
         * Answers with a {@code junit.xml} report, or none.
         *
         * @param result       the result of the envelope
         * @param toolExitCode the tool exit code, or null
         * @param xml          the report, or null for none
         */
        FakeSupervised(String result, Integer toolExitCode, String xml) {
            this.result = result;
            this.toolExitCode = toolExitCode;
            this.xml = xml;
        }

        @Override
        public RunnerRun run(RunnerJob unused, byte[] stdinTar) {
            throw new AssertionError("a supervised job must not use the Java runner");
        }

        @Override
        public RunnerRun runSupervised(SupervisedJob supervised, byte[] stdin) throws RunException {
            this.job = supervised;
            int firstLine = indexOf(stdin, 0);
            int secondLine = indexOf(stdin, firstLine + 1);
            nonce = new String(stdin, 0, firstLine, StandardCharsets.US_ASCII);
            int length = Integer.parseInt(new String(stdin, firstLine + 1, secondLine - firstLine - 1,
                    StandardCharsets.US_ASCII));
            script = new String(stdin, secondLine + 1, length, StandardCharsets.UTF_8);
            bundle = files(Arrays.copyOfRange(stdin, secondLine + 1 + length, stdin.length));
            return new RunnerRun(new RunnerOutcome.Exited(0),
                    new Evidence(envelope(nonce, result, toolExitCode, xml, "out", "err"), "", false));
        }

        private static int indexOf(byte[] bytes, int from) {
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
}
