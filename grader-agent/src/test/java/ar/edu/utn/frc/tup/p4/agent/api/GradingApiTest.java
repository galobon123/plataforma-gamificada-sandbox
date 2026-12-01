package ar.edu.utn.frc.tup.p4.agent.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.p4.agent.config.AgentConfig;
import ar.edu.utn.frc.tup.p4.agent.credential.BearerToken;
import ar.edu.utn.frc.tup.p4.agent.credential.CredentialException;
import ar.edu.utn.frc.tup.p4.agent.credential.CredentialProvider;
import ar.edu.utn.frc.tup.p4.agent.credential.JobTokenCredentialProvider;
import ar.edu.utn.frc.tup.p4.agent.manifest.JobManifest;
import ar.edu.utn.frc.tup.p4.agent.manifest.ManifestException;
import ar.edu.utn.frc.tup.p4.agent.manifest.ManifestParser;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/** The agent asks the API for the manifest and then for the archives (HU-3.2-T3). */
@Timeout(30)
class GradingApiTest {

    private static final String BASE_PATH = "/api/sandbox/public";
    private static final String SECRET = "oidc-secret-xyz";
    private static final String JOB_TOKEN = "eyJhbGciOiJSUzI1NiJ9.eyJqb2IiOiI0MiJ9.c2lnbmF0dXJl";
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

    private static final String MANIFEST_V3_TEMPLATE = """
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
                                       "max_result_bytes": 1048576%2$s}}},
                {"component_id": "web-ui", "source_root": "backend/web-ui", "tests_root": "tests/web-ui",
                 "depends_on": [],
                 "runner": {"image": "ghcr.io/org/runner-java21-junit@sha256:%1$s", "kind": "junit",
                            "limits": {"cpus": 2, "memory_mb": 2048, "pids": 512, "timeout_sec": 120,
                                       "max_result_bytes": 1048576%3$s}}}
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
            """;

    private final List<String> requests = new CopyOnWriteArrayList<>();
    private final List<String> authorizations = new CopyOnWriteArrayList<>();
    private final List<String> capabilities = new CopyOnWriteArrayList<>();
    private final List<String> postedBodies = new CopyOnWriteArrayList<>();
    private final List<String> contentTypes = new CopyOnWriteArrayList<>();
    private final AtomicInteger tokens = new AtomicInteger();
    private final CountDownLatch releaseStalled = new CountDownLatch(1);
    private volatile int status = 200;
    private volatile byte[] body = MANIFEST.getBytes(StandardCharsets.UTF_8);
    private HttpServer server;

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", exchange -> {
            requests.add(exchange.getRequestMethod() + " " + exchange.getRequestURI().getRawPath());
            authorizations.add(exchange.getRequestHeaders().getFirst("Authorization"));
            capabilities.add(exchange.getRequestHeaders().getFirst(GradingApi.AGENT_CAPABILITIES_HEADER));
            contentTypes.add(String.valueOf(exchange.getRequestHeaders().getFirst("Content-Type")));
            postedBodies.add(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            if (exchange.getRequestURI().getPath().startsWith("/silent")) {
                // Not even the headers go out.
                try {
                    releaseStalled.await(20, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                exchange.close();
                return;
            }
            if (exchange.getRequestURI().getPath().startsWith("/stalled")) {
                // Headers and a first chunk go out at once; the rest of the body never comes.
                exchange.sendResponseHeaders(200, 100);
                OutputStream out = exchange.getResponseBody();
                out.write("{\"schema".getBytes(StandardCharsets.UTF_8));
                out.flush();
                try {
                    releaseStalled.await(20, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                exchange.close();
                return;
            }
            exchange.getResponseHeaders().add("Location", "/elsewhere");
            exchange.sendResponseHeaders(status, body.length == 0 ? -1 : body.length);
            if (body.length > 0) {
                exchange.getResponseBody().write(body);
            }
            exchange.close();
        });
        server.start();
    }

    @AfterEach
    void stopServer() {
        releaseStalled.countDown();
        server.stop(0);
    }

    private AgentConfig config(String path) {
        return new AgentConfig("42", URI.create("http://localhost:" + server.getAddress().getPort() + path));
    }

    private CredentialProvider freshTokens() {
        return () -> new BearerToken(SECRET + "-" + tokens.incrementAndGet());
    }

    private GradingApi api() {
        return GradingApi.create(config(BASE_PATH), freshTokens(), 1024);
    }

    private JobManifest manifest() throws Exception {
        body = MANIFEST.getBytes(StandardCharsets.UTF_8);
        return api().fetchManifest();
    }

    private static void assertRejected(ApiException e, int status, String code) {
        assertThat(e.kind()).isEqualTo(ApiException.Kind.REJECTED);
        assertThat(e.status()).isEqualTo(status);
        assertThat(e.code()).isEqualTo(Optional.ofNullable(code));
    }

    private static void assertKind(ApiException e, ApiException.Kind kind) {
        assertThat(e.kind()).isEqualTo(kind);
    }

    private static void assertFailedWithStatus(ApiException e, ApiException.Kind kind, int status) {
        assertThat(e.kind()).isEqualTo(kind);
        assertThat(e.status()).isEqualTo(status);
    }

    @Test
    void fetchesAndParsesTheManifestFromTheJobPathUnderTheBaseUrl() throws Exception {
        JobManifest manifest = api().fetchManifest();

        assertThat(manifest.jobId()).isEqualTo("42");
        assertThat(requests).containsExactly("GET " + BASE_PATH + "/grading-jobs/42/manifest");
        assertThat(capabilities).containsExactly(
                GradingApi.COMPOSITION_V2_CAPABILITY + "," + GradingApi.COMPOSITION_V3_CAPABILITY);
    }

    @Test
    void everyCallCarriesAFreshBearerToken() throws Exception {
        GradingApi api = api();
        JobManifest manifest = api.fetchManifest();
        body = new byte[] {1};

        api.downloadSource(manifest);
        api.downloadTests(manifest);

        assertThat(authorizations).containsExactly("Bearer " + SECRET + "-1", "Bearer " + SECRET + "-2",
                "Bearer " + SECRET + "-3");
    }

    private CredentialProvider countedJobToken() throws Exception {
        CredentialProvider jobToken = JobTokenCredentialProvider.fromEnvironment(
                name -> "GRADER_JOB_TOKEN".equals(name) ? JOB_TOKEN : null);
        return () -> {
            tokens.incrementAndGet();
            return jobToken.token();
        };
    }

    @Test
    void theFourRoutesCarryThePerJobToken() throws Exception {
        GradingApi api = GradingApi.create(config(BASE_PATH), countedJobToken(), 1024);
        JobManifest manifest = api.fetchManifest();
        body = new byte[] {1};
        api.downloadSource(manifest);
        api.downloadTests(manifest);
        status = 204;
        body = new byte[0];

        api.publishResult(manifest, "{}".getBytes(StandardCharsets.UTF_8));

        assertThat(requests).hasSize(4);
        assertThat(authorizations).hasSize(4).containsOnly("Bearer " + JOB_TOKEN);
    }

    @Test
    void aRejectedPerJobTokenIsNotRenewed() throws Exception {
        status = 401;
        body = "{\"code\":\"invalid_token\"}".getBytes(StandardCharsets.UTF_8);
        GradingApi api = GradingApi.create(config(BASE_PATH), countedJobToken(), 1024);

        assertThatThrownBy(api::fetchManifest).isInstanceOfSatisfying(ApiException.class,
                e -> assertThat(e.status()).isEqualTo(401));
        assertThat(tokens).hasValue(1);
        assertThat(requests).hasSize(1);
    }

    @Test
    void downloadsTheArchivesFromThePathsOfTheManifest() throws Exception {
        JobManifest manifest = manifest();
        body = new byte[] {1, 2, 3};
        byte[] source = api().downloadSource(manifest);
        body = new byte[] {4, 5};
        byte[] tests = api().downloadTests(manifest);

        assertThat(source).containsExactly(1, 2, 3);
        assertThat(tests).containsExactly(4, 5);
        assertThat(requests).containsExactly("GET " + BASE_PATH + "/grading-jobs/42/manifest",
                "GET " + BASE_PATH + "/grading-jobs/42/source.tar", "GET " + BASE_PATH + "/grading-jobs/42/tests.tar");
    }

    @Test
    void aProblemResponseExposesTheStatusAndTheCode() {
        status = 409;
        body = "{\"type\":\"about:blank\",\"title\":\"x\",\"code\":\"SANDBOX_JOB_ALREADY_CLAIMED\"}"
                .getBytes(StandardCharsets.UTF_8);

        assertThatThrownBy(() -> api().fetchManifest())
                .isInstanceOfSatisfying(ApiException.class, e -> assertRejected(e, 409, "SANDBOX_JOB_ALREADY_CLAIMED"))
                .hasMessageContaining("409")
                .hasMessageContaining("SANDBOX_JOB_ALREADY_CLAIMED")
                .hasMessageNotContaining(SECRET);
    }

    @Test
    void aBodyThatIsNotAProblemGivesAStatusWithNoCode() {
        status = 502;
        body = "<html>Bad gateway: leaky-body</html>".getBytes(StandardCharsets.UTF_8);

        assertThatThrownBy(() -> api().fetchManifest())
                .isInstanceOfSatisfying(ApiException.class, e -> assertRejected(e, 502, null))
                .hasMessageContaining("502")
                .hasMessageNotContaining("leaky");
    }

    @Test
    void anEmptyErrorBodyGivesAStatusWithNoCode() {
        status = 404;
        body = new byte[0];

        assertThatThrownBy(() -> api().fetchManifest())
                .isInstanceOfSatisfying(ApiException.class, e -> assertRejected(e, 404, null));
    }

    @Test
    void aCodeThatIsNotAPlainIdentifierIsDropped() {
        status = 500;
        body = "{\"code\":\"bad\\ncode with spaces\"}".getBytes(StandardCharsets.UTF_8);

        assertThatThrownBy(() -> api().fetchManifest())
                .isInstanceOfSatisfying(ApiException.class, e -> assertRejected(e, 500, null))
                .hasMessageNotContaining("spaces");
    }

    @Test
    void aHugeErrorBodyIsStillACleanRejection() {
        status = 500;
        body = ("{\"detail\":\"" + "x".repeat(200_000) + "\",\"code\":\"SANDBOX_MANIFEST_UNAVAILABLE\"}")
                .getBytes(StandardCharsets.UTF_8);

        assertThatThrownBy(() -> api().fetchManifest())
                .isInstanceOfSatisfying(ApiException.class, e -> assertRejected(e, 500, null));
    }

    @Test
    void aRedirectIsNotFollowedSoTheBearerStaysOnTheApi() {
        status = 302;
        body = new byte[0];

        assertThatThrownBy(() -> api().fetchManifest())
                .isInstanceOfSatisfying(ApiException.class, e -> assertRejected(e, 302, null));
        assertThat(requests).hasSize(1);
    }

    @Test
    void aTarballOverTheLimitIsRejectedNotCut() throws Exception {
        JobManifest manifest = manifest();
        body = new byte[2048];

        assertThatThrownBy(() -> api().downloadSource(manifest))
                .isInstanceOfSatisfying(ApiException.class,
                        e -> assertFailedWithStatus(e, ApiException.Kind.TOO_LARGE, 200));
    }

    @Test
    void downloadRespectsManifestCustomMaxTarballBytes() throws Exception {
        body = MANIFEST.replace("\"max_result_bytes\": 1048576",
                "\"max_result_bytes\": 1048576, \"max_tarball_bytes\": 4096")
                .getBytes(StandardCharsets.UTF_8);
        JobManifest manifest = api().fetchManifest();

        // 2048 is under the 4096 cap of the manifest, so it succeeds even though the API default is 1024
        body = new byte[2048];
        assertThat(api().downloadSource(manifest)).hasSize(2048);
        assertThat(api().downloadTests(manifest)).hasSize(2048);

        // Over 4096 is rejected as TOO_LARGE
        body = new byte[4097];
        assertThatThrownBy(() -> api().downloadSource(manifest))
                .isInstanceOfSatisfying(ApiException.class,
                        e -> assertFailedWithStatus(e, ApiException.Kind.TOO_LARGE, 200));
        assertThatThrownBy(() -> api().downloadTests(manifest))
                .isInstanceOfSatisfying(ApiException.class,
                        e -> assertFailedWithStatus(e, ApiException.Kind.TOO_LARGE, 200));
    }

    @Test
    void downloadRespectsHighestMaxTarballBytesAcrossV3Components() throws Exception {
        // Component 'api-a' declares 4096, 'web-ui' declares 8192: effective limit must be 8192
        body = MANIFEST_V3_TEMPLATE.formatted("a".repeat(64), ", \"max_tarball_bytes\": 4096",
                ", \"max_tarball_bytes\": 8192")
                .getBytes(StandardCharsets.UTF_8);
        JobManifest manifest = api().fetchManifest();

        // 4097 exceeds api-a's declared cap but is within the highest declared (8192), so it succeeds
        body = new byte[4097];
        assertThat(api().downloadSource(manifest)).hasSize(4097);
        assertThat(api().downloadTests(manifest)).hasSize(4097);

        // Over 8192 is rejected as TOO_LARGE
        body = new byte[8193];
        assertThatThrownBy(() -> api().downloadSource(manifest))
                .isInstanceOfSatisfying(ApiException.class,
                        e -> assertFailedWithStatus(e, ApiException.Kind.TOO_LARGE, 200));
        assertThatThrownBy(() -> api().downloadTests(manifest))
                .isInstanceOfSatisfying(ApiException.class,
                        e -> assertFailedWithStatus(e, ApiException.Kind.TOO_LARGE, 200));
    }

    @Test
    void downloadFallsBackToAgentDefaultWhenNoV3ComponentDeclaresMaxTarballBytes() throws Exception {
        // Neither component declares max_tarball_bytes: effective limit falls back to api default (1024)
        body = MANIFEST_V3_TEMPLATE.formatted("a".repeat(64), "", "").getBytes(StandardCharsets.UTF_8);
        JobManifest manifest = api().fetchManifest();

        // 1024 is at the default limit, so it succeeds
        body = new byte[1024];
        assertThat(api().downloadSource(manifest)).hasSize(1024);
        assertThat(api().downloadTests(manifest)).hasSize(1024);

        // Over 1024 is rejected as TOO_LARGE
        body = new byte[1025];
        assertThatThrownBy(() -> api().downloadSource(manifest))
                .isInstanceOfSatisfying(ApiException.class,
                        e -> assertFailedWithStatus(e, ApiException.Kind.TOO_LARGE, 200));
        assertThatThrownBy(() -> api().downloadTests(manifest))
                .isInstanceOfSatisfying(ApiException.class,
                        e -> assertFailedWithStatus(e, ApiException.Kind.TOO_LARGE, 200));
    }

    @Test
    void aManifestOverTheParserLimitIsRejectedNotCut() {
        body = new byte[ManifestParser.MAX_BYTES + 1];

        assertThatThrownBy(() -> api().fetchManifest())
                .isInstanceOfSatisfying(ApiException.class,
                        e -> assertFailedWithStatus(e, ApiException.Kind.TOO_LARGE, 200));
    }

    @Test
    void aBodyThatStopsMidwayTimesOutInsteadOfHanging() {
        GradingApi api = GradingApi.create(config("/stalled"), freshTokens(), 1024)
                .withDeadline(Duration.ofMillis(300));
        long start = System.nanoTime();

        assertThatThrownBy(api::fetchManifest)
                .isInstanceOfSatisfying(ApiException.class,
                        e -> assertFailedWithStatus(e, ApiException.Kind.TIMEOUT, 200));
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(5));
    }

    @Test
    void aServerThatNeverAnswersTimesOutInsteadOfHanging() {
        GradingApi api = GradingApi.create(config("/silent"), freshTokens(), 1024)
                .withDeadline(Duration.ofMillis(300));

        // The request timeout and the deadline of the whole call end together;
        // whichever fires first, the failure is a timeout.
        for (int attempt = 0; attempt < 5; attempt++) {
            assertThatThrownBy(api::fetchManifest)
                    .isInstanceOfSatisfying(ApiException.class,
                            e -> assertFailedWithStatus(e, ApiException.Kind.TIMEOUT, 0));
        }
    }

    @Test
    void anUnreachableServerIsATransportFailure() {
        AgentConfig config = config(BASE_PATH);
        server.stop(0);
        GradingApi api = GradingApi.create(config, freshTokens(), 1024);

        assertThatThrownBy(api::fetchManifest)
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertKind(e, ApiException.Kind.TRANSPORT);
                    assertThat(e.status()).isZero();
                    assertThat(e.code()).isEmpty();
                });
    }

    @Test
    void aManifestThatFailsValidationKeepsTheParserErrorAsCause() {
        body = MANIFEST.replace("\"job_id\": \"42\"", "\"job_id\": \"43\"").getBytes(StandardCharsets.UTF_8);

        assertThatThrownBy(() -> api().fetchManifest())
                .isInstanceOfSatisfying(ApiException.class,
                        e -> assertFailedWithStatus(e, ApiException.Kind.INVALID_MANIFEST, 200))
                .hasCauseInstanceOf(ManifestException.class);
    }

    @Test
    void publishesTheResultToThePathOfTheManifestWithAFreshToken() throws Exception {
        JobManifest manifest = manifest();
        status = 204;
        body = new byte[0];

        api().publishResult(manifest, "{\"status\":\"TIMEOUT\"}".getBytes(StandardCharsets.UTF_8));

        assertThat(requests).last().isEqualTo("POST " + BASE_PATH + "/grading-jobs/42/result");
        assertThat(postedBodies).last().isEqualTo("{\"status\":\"TIMEOUT\"}");
        assertThat(contentTypes).last().isEqualTo("application/json");
        assertThat(authorizations).last().isEqualTo("Bearer " + SECRET + "-2");
    }

    @Test
    void aResultWithoutManifestGoesToTheResultRouteOfTheConfiguredJob() throws Exception {
        status = 204;
        body = new byte[0];

        api().publishResult("{\"status\":\"INFRA_ERROR\"}".getBytes(StandardCharsets.UTF_8));

        assertThat(requests).last().isEqualTo("POST " + BASE_PATH + "/grading-jobs/42/result");
        assertThat(postedBodies).last().isEqualTo("{\"status\":\"INFRA_ERROR\"}");
        assertThat(contentTypes).last().isEqualTo("application/json");
    }

    @Test
    void anySuccessStatusPublishesTheResult() throws Exception {
        JobManifest manifest = manifest();
        for (int success : new int[] {200, 201, 202, 204}) {
            status = success;
            body = success == 204 ? new byte[0] : "{}".getBytes(StandardCharsets.UTF_8);

            api().publishResult(manifest, new byte[] {'{', '}'});
        }

        assertThat(requests).filteredOn(r -> r.startsWith("POST")).hasSize(4);
    }

    @Test
    void aRejectedResultExposesTheStatusAndTheCode() throws Exception {
        JobManifest manifest = manifest();
        status = 409;
        body = "{\"code\":\"SANDBOX_STALE_CLAIM\"}".getBytes(StandardCharsets.UTF_8);

        assertThatThrownBy(() -> api().publishResult(manifest, new byte[] {'{', '}'}))
                .isInstanceOfSatisfying(ApiException.class, e -> assertRejected(e, 409, "SANDBOX_STALE_CLAIM"))
                .hasMessageNotContaining(SECRET);
    }

    @Test
    void aRedirectOnTheResultIsARejectionAndIsNotFollowed() throws Exception {
        JobManifest manifest = manifest();
        status = 302;
        body = new byte[0];

        assertThatThrownBy(() -> api().publishResult(manifest, new byte[] {'{', '}'}))
                .isInstanceOfSatisfying(ApiException.class, e -> assertRejected(e, 302, null));
        assertThat(requests).filteredOn(r -> r.startsWith("POST")).hasSize(1);
    }

    @Test
    void anOversizedAckOnResultPostIsRejectedAsTooLarge() throws Exception {
        JobManifest manifest = manifest();
        status = 200;
        body = new byte[65 * 1024];

        assertThatThrownBy(() -> api().publishResult(manifest, new byte[] {'{', '}'}))
                .isInstanceOfSatisfying(ApiException.class,
                        e -> assertFailedWithStatus(e, ApiException.Kind.TOO_LARGE, 200));
    }

    @Test
    void anOversizedErrorBodyOnResultPostIsCleanlyRejected() throws Exception {
        JobManifest manifest = manifest();
        status = 500;
        body = ("{\"code\":\"SANDBOX_ERROR\",\"detail\":\"" + "x".repeat(10_000) + "\"}")
                .getBytes(StandardCharsets.UTF_8);

        assertThatThrownBy(() -> api().publishResult(manifest, new byte[] {'{', '}'}))
                .isInstanceOfSatisfying(ApiException.class, e -> assertRejected(e, 500, null))
                .hasMessageNotContaining("xxxx");
    }

    @Test
    void aMalformedJsonErrorOnResultPostDropsBodyAndPreservesStatus() throws Exception {
        JobManifest manifest = manifest();
        status = 400;
        body = "{not-json".getBytes(StandardCharsets.UTF_8);

        assertThatThrownBy(() -> api().publishResult(manifest, new byte[] {'{', '}'}))
                .isInstanceOfSatisfying(ApiException.class, e -> assertRejected(e, 400, null));
    }

    @Test
    void aResultJobMismatchRejectionCapturesStatusAndCode() throws Exception {
        JobManifest manifest = manifest();
        status = 400;
        body = "{\"code\":\"SANDBOX_RESULT_JOB_MISMATCH\"}".getBytes(StandardCharsets.UTF_8);

        assertThatThrownBy(() -> api().publishResult(manifest, new byte[] {'{', '}'}))
                .isInstanceOfSatisfying(ApiException.class,
                        e -> assertRejected(e, 400, "SANDBOX_RESULT_JOB_MISMATCH"))
                .hasMessageContaining("400")
                .hasMessageContaining("SANDBOX_RESULT_JOB_MISMATCH")
                .hasMessageNotContaining(SECRET);
    }

    @Test
    void duplicateResultDeliveryIsIdempotentAcrossCalls() throws Exception {
        JobManifest manifest = manifest();
        status = 200;
        body = "{\"status\":\"ACCEPTED\"}".getBytes(StandardCharsets.UTF_8);

        api().publishResult(manifest, new byte[] {'{', '}'});

        status = 200;
        body = "{\"status\":\"ALREADY_DELIVERED\"}".getBytes(StandardCharsets.UTF_8);
        api().publishResult(manifest, new byte[] {'{', '}'});

        assertThat(requests).filteredOn(r -> r.startsWith("POST")).hasSize(2);
    }

    @Test
    void aResultWithoutATokenSendsNothing() throws Exception {
        JobManifest manifest = manifest();
        requests.clear();
        CredentialProvider failing = () -> {
            throw new CredentialException("no token");
        };
        GradingApi api = GradingApi.create(config(BASE_PATH), failing, 1024);

        assertThatThrownBy(() -> api.publishResult(manifest, new byte[] {'{', '}'}))
                .isInstanceOfSatisfying(ApiException.class, e -> assertKind(e, ApiException.Kind.CREDENTIAL));
        assertThat(requests).isEmpty();
    }

    @Test
    void aCredentialFailureSendsNothing() {
        CredentialProvider failing = () -> {
            throw new CredentialException("no token");
        };
        GradingApi api = GradingApi.create(config(BASE_PATH), failing, 1024);

        assertThatThrownBy(api::fetchManifest)
                .isInstanceOfSatisfying(ApiException.class, e -> assertKind(e, ApiException.Kind.CREDENTIAL))
                .hasCauseInstanceOf(CredentialException.class);
        assertThat(requests).isEmpty();
    }
}
