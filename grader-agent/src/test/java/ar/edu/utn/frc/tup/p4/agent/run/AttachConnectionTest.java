package ar.edu.utn.frc.tup.p4.agent.run;

import static org.assertj.core.api.Assertions.assertThat;

import com.github.dockerjava.core.DefaultDockerClientConfig;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.StandardProtocolFamily;
import java.net.UnixDomainSocketAddress;
import java.nio.channels.Channels;
import java.nio.channels.ServerSocketChannel;
import java.nio.channels.SocketChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;

/**
 * Some proxies answer the attach upgrade with {@code 101} and
 * {@code Content-Length: 0}; the HTTP client then thinks the response is over
 * and pools the connection, and {@code start} would be written into the
 * upgraded stream. A fake daemon on a Unix socket behaves like that proxy and
 * records whether {@code start} ever arrives on the attach connection.
 */
@EnabledOnOs(OS.LINUX)
class AttachConnectionTest {

    private static final String NO_CONTENT = "HTTP/1.1 204 No Content\r\n\r\n";

    private final CompletableFuture<Boolean> startOnAttachConnection = new CompletableFuture<>();
    private Path dir;
    private ServerSocketChannel server;

    @BeforeEach
    void listen() throws IOException {
        dir = Files.createTempDirectory(Path.of("/tmp"), "fk");
        server = ServerSocketChannel.open(StandardProtocolFamily.UNIX);
        server.bind(UnixDomainSocketAddress.of(dir.resolve("d.sock")));
        Thread.ofVirtual().start(this::acceptLoop);
    }

    @AfterEach
    void stop() throws IOException {
        server.close();
        try (var paths = Files.walk(dir)) {
            paths.sorted(java.util.Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
        }
    }

    @Test
    @Timeout(20)
    void startNeverTravelsOnTheAttachConnection() throws Exception {
        var config = DefaultDockerClientConfig.createDefaultConfigBuilder()
                .withApiVersion(DockerClients.API_VERSION)
                .withDockerHost("unix://" + dir.resolve("d.sock")).build();
        Path in = Files.createDirectory(dir.resolve("in"));
        Path out = Files.createDirectory(dir.resolve("out"));
        DockerEngine engine = DockerClients.connect(config);
        try {
            RunnerJob job = new RunnerJob("img", new RunnerLimits(1, 64, 10, 5), in, out, "attach-it");
            CompletableFuture<?> run = CompletableFuture.runAsync(() -> {
                try {
                    // Twice on one engine: a connection left in a pool must not be reused by the next attach.
                    new RunnerContainer(engine, System.err).execute(job, "tar".getBytes(StandardCharsets.UTF_8));
                    new RunnerContainer(engine, System.err).execute(job, "tar".getBytes(StandardCharsets.UTF_8));
                } catch (RunException e) {
                    throw new IllegalStateException(e);
                }
            });
            // Whichever comes first: the run ends or start is seen on the attach connection.
            CompletableFuture.anyOf(run, startOnAttachConnection).get(10, TimeUnit.SECONDS);
            assertThat(startOnAttachConnection).as("start sent on the attach connection").isNotDone();
            run.get(10, TimeUnit.SECONDS);
        } finally {
            engine.close();
        }
    }

    private void acceptLoop() {
        try {
            while (true) {
                SocketChannel channel = server.accept();
                Thread.ofVirtual().start(() -> serve(channel));
            }
        } catch (IOException closed) {
            // the test ended
        }
    }

    private void serve(SocketChannel channel) {
        try (channel) {
            InputStream in = Channels.newInputStream(channel);
            OutputStream out = Channels.newOutputStream(channel);
            for (String head = head(in); head != null; head = head(in)) {
                String line = head.substring(0, head.indexOf("\r\n"));
                if (line.contains("/attach")) {
                    out.write(("HTTP/1.1 101 UPGRADED\r\nContent-Length: 0\r\nConnection: Upgrade\r\n"
                            + "Upgrade: tcp\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
                    out.flush();
                    hijacked(in, out);
                    return;
                }
                skipBody(in, head);
                reply(out, line);
                if (line.contains("/logs")) {
                    return;
                }
            }
        } catch (IOException ignored) {
            // the client closed the connection
        }
    }

    // Raw stream until the client closes it; a start here is the bug.
    private void hijacked(InputStream in, OutputStream out) throws IOException {
        StringBuilder seen = new StringBuilder();
        byte[] buffer = new byte[512];
        boolean answered = false;
        for (int n = in.read(buffer); n >= 0; n = in.read(buffer)) {
            seen.append(new String(buffer, 0, n, StandardCharsets.ISO_8859_1));
            if (!answered && seen.indexOf("/start HTTP/1.1") >= 0) {
                answered = true;
                startOnAttachConnection.complete(true);
                out.write(NO_CONTENT.getBytes(StandardCharsets.US_ASCII));
                out.flush();
            }
        }
    }

    private static void reply(OutputStream out, String line) throws IOException {
        String response;
        if (line.contains("/containers/create")) {
            response = json("{\"Id\":\"abc\",\"Warnings\":[]}", 201, "Created");
        } else if (line.contains("/wait")) {
            response = json("{\"StatusCode\":0}", 200, "OK");
        } else if (line.contains("/json")) {
            response = json("{\"State\":{\"OOMKilled\":false}}", 200, "OK");
        } else if (line.contains("/logs")) {
            response = "HTTP/1.1 200 OK\r\nContent-Type: application/vnd.docker.raw-stream\r\n"
                    + "Connection: close\r\n\r\n\u0001\0\0\0\0\0\0\u0002hi";
        } else {
            response = NO_CONTENT;
        }
        out.write(response.getBytes(StandardCharsets.UTF_8));
        out.flush();
    }

    private static String json(String body, int status, String reason) {
        return "HTTP/1.1 " + status + " " + reason + "\r\nContent-Type: application/json\r\nContent-Length: "
                + body.getBytes(StandardCharsets.UTF_8).length + "\r\n\r\n" + body;
    }

    // The request head, or null at end of stream.
    private static String head(InputStream in) throws IOException {
        ByteArrayOutputStream head = new ByteArrayOutputStream();
        for (int b = in.read(); b >= 0; b = in.read()) {
            head.write(b);
            String text = head.toString(StandardCharsets.ISO_8859_1);
            if (text.endsWith("\r\n\r\n")) {
                return text;
            }
        }
        return null;
    }

    private static void skipBody(InputStream in, String head) throws IOException {
        for (String header : head.split("\r\n")) {
            if (header.regionMatches(true, 0, "Content-Length:", 0, "Content-Length:".length())) {
                in.readNBytes(Integer.parseInt(header.substring(header.indexOf(':') + 1).trim()));
            }
        }
    }
}
