package ar.edu.utn.frc.tup.p4.agent.api;

import ar.edu.utn.frc.tup.p4.agent.config.AgentConfig;
import ar.edu.utn.frc.tup.p4.agent.credential.BearerToken;
import ar.edu.utn.frc.tup.p4.agent.credential.BoundedBodySubscriber;
import ar.edu.utn.frc.tup.p4.agent.credential.CredentialException;
import ar.edu.utn.frc.tup.p4.agent.credential.CredentialProvider;
import ar.edu.utn.frc.tup.p4.agent.manifest.ApiPaths;
import ar.edu.utn.frc.tup.p4.agent.manifest.JobManifest;
import ar.edu.utn.frc.tup.p4.agent.manifest.ManifestException;
import ar.edu.utn.frc.tup.p4.agent.manifest.ManifestParser;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.OptionalLong;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.IntPredicate;
import java.util.regex.Pattern;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Asks the API for the manifest and archives, posts the result; one try per call. */
@SuppressWarnings("PMD.GodClass")
public final class GradingApi {

    /** Capability token sent when requesting a manifest. */
    public static final String AGENT_CAPABILITIES_HEADER = "X-Agent-Capabilities";
    /** Composition manifest capability advertised by this agent. */
    public static final String COMPOSITION_V2_CAPABILITY = "composition-v2";
    /** Per-component manifest capability advertised by this agent (issue 725). */
    public static final String COMPOSITION_V3_CAPABILITY = "composition-v3";
    /** The capabilities this agent announces, comma-separated as the header expects. */
    private static final String AGENT_CAPABILITIES = COMPOSITION_V2_CAPABILITY + "," + COMPOSITION_V3_CAPABILITY;

    /** The server's default cap for an archive it fetches. */
    public static final long DEFAULT_MAX_TARBALL_BYTES = 10L * 1024 * 1024;
    /** Time to open the connection. */
    public static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(5);
    /** Time to get a whole response, body included. */
    public static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(60);

    /** An error body is read up to this size and no further. */
    private static final int MAX_ERROR_BYTES = 4 * 1024;
    /** A success answer to the result is read up to this size and no further. */
    private static final int MAX_ACK_BYTES = 64 * 1024;
    /** A problem code is a plain upper-case identifier, like SANDBOX_STALE_CLAIM. */
    private static final Pattern CODE = Pattern.compile("[A-Z][A-Z0-9_]{0,63}");
    /** Reads the problem body. */
    private static final JsonMapper MAPPER = JsonMapper.builder().build();

    /** Shared client; thread-safe. */
    private final HttpClient http;
    /** Job id and API base URL. */
    private final AgentConfig config;
    /** Asked for a new token on every call. */
    private final CredentialProvider credentials;
    /** Largest archive accepted, in bytes. */
    private final long maxTarballBytes;
    /** Deadline for a whole call. */
    private final Duration timeout;

    private GradingApi(HttpClient client, AgentConfig agentConfig, CredentialProvider provider, long maxBytes,
            Duration deadline) {
        this.http = client;
        this.config = agentConfig;
        this.credentials = provider;
        this.maxTarballBytes = maxBytes;
        this.timeout = deadline;
    }

    /**
     * Creates the client; redirects are never followed.
     *
     * @param agentConfig     the job id and the API base URL
     * @param provider        source of a token for every call
     * @param maxTarballBytes largest archive accepted, in bytes
     * @return the client
     */
    public static GradingApi create(AgentConfig agentConfig, CredentialProvider provider, long maxTarballBytes) {
        HttpClient client = HttpClient.newBuilder()
                .connectTimeout(CONNECT_TIMEOUT)
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
        return new GradingApi(client, agentConfig, provider, maxTarballBytes, REQUEST_TIMEOUT);
    }

    /**
     * Copies the client with another deadline for a whole call.
     *
     * @param deadline time to get a whole response, body included
     * @return a client that is otherwise the same
     */
    public GradingApi withDeadline(Duration deadline) {
        return new GradingApi(http, config, credentials, maxTarballBytes, deadline);
    }

    /**
     * Asks for the manifest; this also claims the job for this run.
     *
     * @return the validated manifest
     * @throws ApiException if the call fails or the manifest is not valid
     */
    public JobManifest fetchManifest() throws ApiException {
        URI url = ApiPaths.url(config.apiBaseUrl(), "/grading-jobs/" + config.jobId() + "/manifest");
        byte[] content = getManifest(url);
        try {
            return ManifestParser.parse(content, config.jobId());
        } catch (ManifestException e) {
            throw ApiException.failed(ApiException.Kind.INVALID_MANIFEST, "the manifest is not valid",
                    HttpURLConnection.HTTP_OK, e);
        }
    }

    private byte[] getManifest(URI url) throws ApiException {
        HttpRequest request = request(url)
                .header(AGENT_CAPABILITIES_HEADER, AGENT_CAPABILITIES)
                .GET().build();
        return send("manifest request", request, ManifestParser.MAX_BYTES,
                status -> status == HttpURLConnection.HTTP_OK);
    }

    /**
     * Downloads the source archive of the run; ask for the manifest first.
     *
     * @param manifest the manifest of the job
     * @return the bytes of the archive
     * @throws ApiException if the call fails
     */
    public byte[] downloadSource(JobManifest manifest) throws ApiException {
        return get("source download", ApiPaths.url(config.apiBaseUrl(), manifest.paths().source()),
                effectiveMaxTarballBytes(manifest));
    }

    /**
     * Downloads the hidden tests archive; ask for the manifest first.
     *
     * @param manifest the manifest of the job
     * @return the bytes of the archive
     * @throws ApiException if the call fails
     */
    public byte[] downloadTests(JobManifest manifest) throws ApiException {
        return get("tests download", ApiPaths.url(config.apiBaseUrl(), manifest.paths().tests()),
                effectiveMaxTarballBytes(manifest));
    }

    private long effectiveMaxTarballBytes(JobManifest manifest) {
        if (manifest == null) {
            return maxTarballBytes;
        }
        if (manifest.runner() != null && manifest.runner().maxTarballBytes().isPresent()) {
            return manifest.runner().maxTarballBytes().getAsLong();
        }
        if (manifest.components() != null) {
            OptionalLong declared = manifest.components().stream()
                    .filter(spec -> spec.runner() != null)
                    .mapToLong(spec -> spec.runner().maxTarballBytes().orElse(-1))
                    .filter(value -> value >= 0)
                    .max();
            if (declared.isPresent()) {
                return declared.getAsLong();
            }
        }
        return maxTarballBytes;
    }

    /**
     * Names the job this client talks about.
     *
     * @return the configured job id, the one in every route
     */
    public String jobId() {
        return config.jobId();
    }

    /**
     * Posts the result of the run to the path the manifest names.
     *
     * @param manifest the manifest of the job
     * @param result   the result JSON, as {@code AgentResultJson} renders it
     * @throws ApiException if the call fails or the status is not 2xx
     */
    public void publishResult(JobManifest manifest, byte[] result) throws ApiException {
        post(manifest.paths().result(), result);
    }

    /**
     * Posts a result to the result route of the configured job, with no manifest.
     *
     * @param result the result JSON, as {@code AgentResultJson} renders it
     * @throws ApiException if the call fails or the status is not 2xx
     */
    public void publishResult(byte[] result) throws ApiException {
        // The route the api serves for the job; the manifest names the same one.
        post("/grading-jobs/" + config.jobId() + "/result", result);
    }

    private void post(String path, byte[] result) throws ApiException {
        // The success status is provisional on the server: any 2xx counts.
        HttpRequest request = request(ApiPaths.url(config.apiBaseUrl(), path))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofByteArray(result))
                .build();
        send("result post", request, MAX_ACK_BYTES, GradingApi::isSuccess);
    }

    private byte[] get(String operation, URI url, long maxBytes) throws ApiException {
        HttpRequest request = request(url).GET().build();
        return send(operation, request, maxBytes, status -> status == HttpURLConnection.HTTP_OK);
    }

    private HttpRequest.Builder request(URI url) throws ApiException {
        return HttpRequest.newBuilder(url)
                .timeout(timeout)
                .header("Authorization", "Bearer " + freshToken().value());
    }

    private static boolean isSuccess(int status) {
        return status >= HttpURLConnection.HTTP_OK && status < HttpURLConnection.HTTP_MULT_CHOICE;
    }

    private byte[] send(String operation, HttpRequest request, long maxBytes, IntPredicate accepted)
            throws ApiException {
        Reading reading = new Reading();
        CompletableFuture<HttpResponse<byte[]>> exchange = http.sendAsync(request, info -> {
            reading.status = info.statusCode();
            reading.accepted = accepted.test(info.statusCode());
            reading.noteRetryAfter(info.headers());
            // An error body is only looked at for its code, so its limit is small.
            reading.body = new BoundedBodySubscriber(reading.accepted ? maxBytes : MAX_ERROR_BYTES);
            return reading.body;
        });
        HttpResponse<byte[]> response = await(operation, exchange, reading);
        if (!accepted.test(response.statusCode())) {
            throw ApiException.rejected(operation, response.statusCode(), problemCode(response.body()),
                    reading.retryAfter);
        }
        return response.body();
    }

    private BearerToken freshToken() throws ApiException {
        try {
            return credentials.token();
        } catch (CredentialException e) {
            throw ApiException.failed(ApiException.Kind.CREDENTIAL, "no token could be obtained", e);
        }
    }

    private HttpResponse<byte[]> await(String operation, CompletableFuture<HttpResponse<byte[]>> exchange,
            Reading reading) throws ApiException {
        try {
            // Unlike the request timeout, this also bounds the body.
            return exchange.get(timeout.toMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            exchange.cancel(true);
            throw ApiException.failed(ApiException.Kind.TIMEOUT,
                    operation + " timed out after " + timeout.toMillis() + " ms", reading.status, e);
        } catch (ExecutionException e) {
            if (reading.body != null && reading.body.overflowed()) {
                if (!reading.accepted) {
                    throw ApiException.rejectedUnread(operation, reading.status, reading.retryAfter, e);
                }
                throw ApiException.failed(ApiException.Kind.TOO_LARGE, operation + " got too large a body", reading.status, e);
            }
            if (e.getCause() instanceof HttpTimeoutException) {
                // The request timeout ends with the deadline and may fire first.
                throw ApiException.failed(ApiException.Kind.TIMEOUT,
                        operation + " timed out after " + timeout.toMillis() + " ms", reading.status, e);
            }
            String kind = e.getCause() == null ? "unknown" : e.getCause().getClass().getSimpleName();
            throw ApiException.failed(ApiException.Kind.TRANSPORT, operation + " failed: " + kind, reading.status, e);
        } catch (InterruptedException e) {
            exchange.cancel(true);
            Thread.currentThread().interrupt();
            throw ApiException.failed(ApiException.Kind.TRANSPORT, operation + " was interrupted", reading.status, e);
        }
    }

    /** What the response handler saw, read back when the exchange fails. */
    private static final class Reading {
        /** Status of the response; 0 until the headers arrive. */
        private volatile int status;
        /** Whether the status is a success for the call. */
        private volatile boolean accepted;
        /** Collector of the body; null until the headers arrive. */
        private volatile BoundedBodySubscriber body;
        /** Wait the Retry-After header asked for; null when absent. */
        private volatile Duration retryAfter;

        private void noteRetryAfter(HttpHeaders headers) {
            retryAfter = ApiException.parseRetryAfter(headers.firstValue("Retry-After").orElse(null));
        }
    }

    private static String problemCode(byte[] body) {
        try {
            JsonNode code = MAPPER.readTree(body).path("code");
            return code.isString() && CODE.matcher(code.asString()).matches() ? code.asString() : null;
        } catch (JacksonException e) {
            // The parser message may quote the body, so it is dropped on purpose.
            return null;
        }
    }
}
