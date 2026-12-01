package ar.edu.utn.frc.tup.p4.agent.run;

import com.github.dockerjava.core.DefaultDockerClientConfig;
import com.github.dockerjava.core.DockerClientConfig;
import com.github.dockerjava.core.DockerClientImpl;
import com.github.dockerjava.transport.DockerHttpClient;
import com.github.dockerjava.zerodep.ZerodepDockerHttpClient;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

/**
 * Builds the Docker clients over the local daemon socket. Only {@code unix://}
 * and {@code npipe://} are accepted: over TCP the abrupt close that gives the
 * container its stdin end-of-file can drop bytes already sent.
 */
public final class DockerClients {

    /** Docker API version, fixed in the client; needs Docker 25 or later. */
    static final String API_VERSION = "1.44";

    /** Schemes of a local socket. */
    private static final Set<String> LOCAL_SCHEMES = Set.of("unix", "npipe");
    /** Most connections of a client. */
    private static final int MAX_CONNECTIONS = 20;
    /** Time to open the connection. */
    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(5);
    /** Time for any daemon call but wait. */
    private static final Duration CALL_TIMEOUT = Duration.ofSeconds(30);
    /** Longest wait: the largest run plus its allowance, rounded up. */
    private static final Duration WAIT_TIMEOUT = Duration.ofHours(25);

    private DockerClients() {
    }

    /**
     * Connects with the environment configuration, like DOCKER_HOST.
     *
     * @return the clients of the lifecycle
     * @throws RunException if the configured host is not a local socket
     */
    public static DockerEngine connect() throws RunException {
        return connect(DefaultDockerClientConfig.createDefaultConfigBuilder().withApiVersion(API_VERSION).build());
    }

    /**
     * Connects with an explicit configuration.
     *
     * @param config the resolved daemon configuration
     * @return the clients of the lifecycle
     * @throws RunException if the configured host is not a local socket
     */
    static DockerEngine connect(DockerClientConfig config) throws RunException {
        requireLocalSocket(config.getDockerHost());
        DockerHttpClient control = httpClient(config, CALL_TIMEOUT);
        DockerHttpClient waiter = httpClient(config, WAIT_TIMEOUT);
        return new DockerEngine(DockerClientImpl.getInstance(config, control),
                DockerClientImpl.getInstance(config, waiter), new OneShot(() -> httpClient(config, CALL_TIMEOUT)));
    }

    /**
     * Fails unless the host is a local socket.
     *
     * @param host the daemon host
     * @throws RunException if the scheme is not unix or npipe
     */
    static void requireLocalSocket(URI host) throws RunException {
        if (host == null || host.getScheme() == null || !LOCAL_SCHEMES.contains(host.getScheme())) {
            throw new RunException("docker host must be a local unix or npipe socket");
        }
    }

    /**
     * Transport for the stdin attach: each call opens its own client and the
     * returned response closes it. A proxy may answer the upgrade with
     * {@code Content-Length: 0}; the HTTP client would then pool the hijacked
     * connection and send the next call (start) into the upgraded stream.
     *
     * @param factory opens a client for one call
     */
    private record OneShot(Supplier<DockerHttpClient> factory) implements DockerHttpClient {

        @Override
        @SuppressWarnings("PMD.CloseResource") // the caller closes the response, which closes the client
        public Response execute(Request request) {
            DockerHttpClient client = factory.get();
            try {
                Response response = client.execute(request);
                return new Response() {
                    @Override
                    public int getStatusCode() {
                        return response.getStatusCode();
                    }

                    @Override
                    public Map<String, List<String>> getHeaders() {
                        return response.getHeaders();
                    }

                    @Override
                    public String getHeader(String name) {
                        return response.getHeader(name);
                    }

                    @Override
                    public InputStream getBody() {
                        return response.getBody();
                    }

                    @Override
                    public void close() {
                        try (client) {
                            response.close();
                        } catch (IOException ignored) {
                            // the attach is over; there is nothing left to report
                        }
                    }
                };
            } catch (RuntimeException e) {
                closeQuietly(client);
                throw e;
            }
        }

        @Override
        public void close() {
            // Nothing to release: every client is closed with its response.
        }

        private static void closeQuietly(DockerHttpClient client) {
            try {
                client.close();
            } catch (IOException ignored) {
                // the attach is over; there is nothing left to report
            }
        }
    }

    private static DockerHttpClient httpClient(DockerClientConfig config, Duration responseTimeout) {
        return new ZerodepDockerHttpClient.Builder()
                .dockerHost(config.getDockerHost())
                .sslConfig(config.getSSLConfig())
                .maxConnections(MAX_CONNECTIONS)
                .connectionTimeout(CONNECT_TIMEOUT)
                .responseTimeout(responseTimeout)
                .build();
    }
}
