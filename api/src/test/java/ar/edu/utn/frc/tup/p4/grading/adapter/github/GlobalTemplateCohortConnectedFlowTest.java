package ar.edu.utn.frc.tup.p4.grading.adapter.github;

import ar.edu.utn.frc.tup.p4.executions.domain.ExecutionStatus;
import ar.edu.utn.frc.tup.p4.executions.domain.RepoRef;
import ar.edu.utn.frc.tup.p4.TestOrganizationIds;
import ar.edu.utn.frc.tup.p4.authz.ServiceTokenProvider;
import ar.edu.utn.frc.tup.p4.grading.adapter.AgentResultReader;
import ar.edu.utn.frc.tup.p4.grading.adapter.AgentResultStatus;
import ar.edu.utn.frc.tup.p4.grading.domain.config.GradingConfig;
import ar.edu.utn.frc.tup.p4.grading.domain.config.GradingSelect;
import ar.edu.utn.frc.tup.p4.grading.domain.config.GradingSuite;
import ar.edu.utn.frc.tup.p4.grading.domain.config.ScoringMode;
import ar.edu.utn.frc.tup.p4.grading.domain.port.GitHubTokenProvider;
import ar.edu.utn.frc.tup.p4.grading.domain.port.PermanentDownloadException;
import ar.edu.utn.frc.tup.p4.grading.domain.scoring.ScoreResult;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import org.apache.commons.compress.archivers.tar.TarArchiveEntry;
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream;
import org.apache.commons.compress.compressors.gzip.GzipCompressorInputStream;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Sandbox half of the required connected local scenario. It consumes the final
 * Practical producer handoff (producer head 9d857421, global template org plus
 * cohort org, same App, two installations) and replays its recorded
 * installation token and GitHub tarball exchanges against the real M2M token
 * client, the real per-repository token provider and the real tarball
 * downloader. Only the M2M transport fields are adapted to the real Sandbox
 * contract, because the producer still records its pre-contract MS scope: the
 * fixture is adapted, not vendored unchanged. The recorded evaluation result is
 * then scored against the same source and tests bytes, so the two halves share
 * one produced artifact instead of unrelated unit fixtures.
 */
class GlobalTemplateCohortConnectedFlowTest {

    /** Final Practical producer head whose material, refs and tokens are consumed. */
    private static final String PRODUCER_HEAD = "9d857421a176f1d6184fa67994000bdbb113d97d";

    /** Real M2M contract: registered Sandbox service client. */
    private static final String CONTRACT_CLIENT_ID = "sandbox-service";

    /** Real M2M contract: Practical destination service. */
    private static final String CONTRACT_AUDIENCE = "practical-challenge-service";

    /** Real M2M contract: granted read-only scope. */
    private static final String CONTRACT_SCOPE = "practical-challenge.ping.read";

    /** Owning organization carried by the persisted grading job. */
    private static final UUID JOB_ORGANIZATION = TestOrganizationIds.ORGANIZATION_ID;

    /** Final producer handoff adapted only on its M2M transport fields. */
    private static final String FIXTURE =
            "/ar/edu/utn/frc/tup/p4/grading/adapter/github/connected/global-template-cohort-handoff.json";

    /** Installation-token route of Practical (same published wire). */
    private static final String INSTALLATION_PATH =
            "/api/practical-challenge/workspace/github/installation-tokens";

    /** GitHub API prefix of the shared fake platform. */
    private static final String GITHUB_PATH = "/api/github/";

    /** Largest accepted tarball in this scenario. */
    private static final long MAX_TARBALL_BYTES = 4L * 1024L * 1024L;

    /** Timeout of the local fake calls. */
    private static final long TIMEOUT_MS = 5000L;

    /** JSON codec, also used to read the produced handoff. */
    private static final ObjectMapper MAPPER = new ObjectMapper();

    @Test
    void consumesPracticalProducedHandoffWithOneTokenPerRepositoryAndScoresItsResult() throws Exception {
        final JsonNode fixture = fixture();
        assertThat(fixture.path("schema_version").asInt()).isEqualTo(1);
        assertThat(fixture.path("producer").path("head").asText()).isEqualTo(PRODUCER_HEAD);
        assertThat(fixture.path("gateway").path("client_id").asText()).isEqualTo(CONTRACT_CLIENT_ID);
        assertThat(fixture.path("gateway").path("audience").asText()).isEqualTo(CONTRACT_AUDIENCE);
        assertThat(fixture.path("gateway").path("scope").asText()).isEqualTo(CONTRACT_SCOPE);
        final JsonNode sourceMaterial = fixture.path("materials").path("source");
        final JsonNode testsMaterial = fixture.path("materials").path("tests");
        final byte[] expectedSource = decoded(sourceMaterial);
        final byte[] expectedTests = decoded(testsMaterial);
        assertThat(sha256(expectedSource)).isEqualTo(sourceMaterial.path("sha256").asText());
        assertThat(sha256(expectedTests)).isEqualTo(testsMaterial.path("sha256").asText());
        assertThat(sourceMaterial.path("contains_private_tests").asBoolean()).isFalse();
        assertThat(testsMaterial.path("contains_private_tests").asBoolean()).isTrue();

        final RepoRef sourceRef = new RepoRef(fixture.path("cohort").path("source_repository").asText(),
                fixture.path("cohort").path("source_ref").asText());
        final RepoRef testsRef = new RepoRef(fixture.path("global").path("tests_repository").asText(),
                fixture.path("global").path("tests_ref").asText());
        assertThat(sourceRef.repo()).isNotEqualTo(testsRef.repo());
        assertThat(sha256(expectedSource)).isNotEqualTo(sha256(expectedTests));

        try (FakePlatform platform = new FakePlatform(fixture)) {
            final GitHubContentsClientHttp client = contentsClient(platform, provider(platform, fixture));
            final byte[] source = client.fetchTarball(sourceRef, JOB_ORGANIZATION);
            final byte[] tests = client.fetchTarball(testsRef, JOB_ORGANIZATION);

            assertThat(source).isEqualTo(expectedSource);
            assertThat(tests).isEqualTo(expectedTests);
            assertTokenRouting(platform, fixture, sourceRef.repo(), testsRef.repo());
            assertCrossRepositoryTokenRejected(platform, fixture, sourceRef, testsRef);
            assertPrivateTestsStayOutOfSource(sourceMaterial, testsMaterial, source, tests);
            assertEvaluationBindsToTheSameBytes(fixture, source, tests);
        }
    }

    private static GitHubContentsClientHttp contentsClient(final FakePlatform platform,
            final GitHubTokenProvider provider) {
        return new GitHubContentsClientHttp(platform.url() + GITHUB_PATH, MAX_TARBALL_BYTES,
                Duration.ofMillis(TIMEOUT_MS), provider, null, true);
    }

    private static PracticalGitHubTokenProvider provider(final FakePlatform platform, final JsonNode fixture) {
        return provider(platform, fixture, fixture.path("gateway").path("scope").asText());
    }

    private static PracticalGitHubTokenProvider provider(final FakePlatform platform, final JsonNode fixture,
            final String scope) {
        final JsonNode gateway = fixture.path("gateway");
        final Map<UUID, String> cached = new ConcurrentHashMap<>();
        final ServiceTokenProvider tokens = (audience, scopes, onBehalfOf, organizationId) -> {
            if (organizationId == null || !CONTRACT_AUDIENCE.equals(audience) || !CONTRACT_SCOPE.equals(scope)
                    || !List.of(scope).equals(List.copyOf(scopes))) {
                throw new PermanentDownloadException("service-token request is outside the approved test contract");
            }
            platform.requestedOrganizations.add(organizationId);
            return cached.computeIfAbsent(organizationId, ignored -> {
                platform.gatewayRequests.incrementAndGet();
                return gateway.path("access_token").asText();
            });
        };
        final PracticalGitHubTokenProperties properties = new PracticalGitHubTokenProperties(true,
                platform.url(), gateway.path("audience").asText(), scope, INSTALLATION_PATH, TIMEOUT_MS, true);
        return new PracticalGitHubTokenProvider(tokens, properties);
    }

    @Test
    void rejectsAnUnapprovedPracticalScopeBeforeCallingTheEndpoint() throws Exception {
        final JsonNode fixture = fixture();
        try (FakePlatform platform = new FakePlatform(fixture)) {
            final PracticalGitHubTokenProvider wrongScope =
                    provider(platform, fixture, "MS");
            assertThatThrownBy(() -> wrongScope.tokenFor(JOB_ORGANIZATION, "cohort-org-2026/source"))
                    .isInstanceOf(PermanentDownloadException.class);

            assertThat(platform.gatewayRequests).hasValue(0);
        }
    }

    private static void assertTokenRouting(final FakePlatform platform, final JsonNode fixture,
            final String sourceRepo, final String testsRepo) {
        assertThat(platform.gatewayRequests).hasValue(1);
        assertThat(platform.requestedOrganizations).containsOnly(JOB_ORGANIZATION);
        assertThat(platform.installationRequests).hasValue(2);
        assertThat(platform.tokenByRepository).containsKeys(sourceRepo, testsRepo);
        assertThat(platform.requestedRepositories).containsExactlyInAnyOrder(sourceRepo, testsRepo);
        assertThat(platform.tokenByRepository.get(sourceRepo)).isNotEqualTo(
                platform.tokenByRepository.get(testsRepo));
        assertThat(platform.acceptedBearerByRepository).containsEntry(sourceRepo,
                platform.tokenByRepository.get(sourceRepo));
        assertThat(platform.acceptedBearerByRepository).containsEntry(testsRepo,
                platform.tokenByRepository.get(testsRepo));
        assertThat(fixture.path("cohort").path("installation_id").asLong())
                .isNotEqualTo(fixture.path("global").path("installation_id").asLong());
        assertThat(tokenRecord(fixture, sourceRepo).path("installation_id").asLong())
                .isEqualTo(fixture.path("cohort").path("installation_id").asLong());
        assertThat(tokenRecord(fixture, testsRepo).path("installation_id").asLong())
                .isEqualTo(fixture.path("global").path("installation_id").asLong());
    }

    private static void assertCrossRepositoryTokenRejected(final FakePlatform platform, final JsonNode fixture,
            final RepoRef sourceRef, final RepoRef testsRef) {
        final String testsToken = tokenRecord(fixture, testsRef.repo()).path("token").asText();
        final GitHubTokenProvider wrongToken = (String... repos) -> testsToken;
        final GitHubContentsClientHttp crossRepo = contentsClient(platform, wrongToken);

        assertThatThrownBy(() -> crossRepo.fetchTarball(sourceRef))
                .isInstanceOf(PermanentDownloadException.class);
        assertThat(platform.crossRepositoryRejections).hasValue(1);
    }

    private static void assertPrivateTestsStayOutOfSource(final JsonNode sourceMaterial,
            final JsonNode testsMaterial, final byte[] source, final byte[] tests) throws IOException {
        final List<String> sourceEntries = entryPaths(source);
        final List<String> testsEntries = entryPaths(tests);
        final List<String> privateTestEntries = testsEntries.stream()
                .filter(GlobalTemplateCohortConnectedFlowTest::isPrivateTest)
                .toList();

        assertThat(sourceEntries).containsExactlyInAnyOrderElementsOf(textList(sourceMaterial.path("entry_paths")));
        assertThat(testsEntries).containsExactlyInAnyOrderElementsOf(textList(testsMaterial.path("entry_paths")));
        assertThat(privateTestEntries).isNotEmpty();
        assertThat(sourceEntries).doesNotContainAnyElementsOf(privateTestEntries);
        assertThat(sourceEntries).anyMatch(path -> path.startsWith("src/main/"));
        assertThat(testsEntries).anyMatch(GlobalTemplateCohortConnectedFlowTest::isPrivateTest);
    }

    private static boolean isPrivateTest(final String path) {
        return path.contains("src/test/java/") && path.endsWith(".java");
    }

    private static void assertEvaluationBindsToTheSameBytes(final JsonNode fixture,
            final byte[] source, final byte[] tests) {
        final JsonNode evaluation = fixture.path("evaluation");
        assertThat(evaluation.path("source_sha256").asText()).isEqualTo(sha256(source));
        assertThat(evaluation.path("tests_sha256").asText()).isEqualTo(sha256(tests));
        final String resultJson = evaluation.path("result").toString();
        assertThat(AgentResultStatus.of(resultJson)).isEqualTo(ExecutionStatus.COMPLETED);

        final JsonNode result = evaluation.path("result");
        final String suiteId = result.path("suites").path(0).path("id").asText();
        final String testClass = result.path("tests").path(0).path("class_name").asText();
        assertThat(suiteId).isNotBlank();
        assertThat(testClass).isNotBlank();

        final GradingConfig config = new GradingConfig(1, "java21-junit", "runner-image@sha256:abc", null,
                List.of(new GradingSuite(suiteId, suiteId, evaluation.path("score_max").asInt(),
                        new GradingSelect(List.of(testClass)), ScoringMode.PROPORTIONAL)));
        final ScoreResult score = AgentResultReader.score(config, resultJson);
        assertThat(score.earned()).isEqualByComparingTo(new BigDecimal(evaluation.path("score_earned").asText()));
        assertThat(score.max()).isEqualByComparingTo(new BigDecimal(evaluation.path("score_max").asText()));
    }

    private static JsonNode tokenRecord(final JsonNode fixture, final String repository) {
        for (final JsonNode record : fixture.path("installation_tokens")) {
            if (repository.equals(record.path("repository").asText())) {
                return record;
            }
        }
        throw new AssertionError("the Practical handoff has no installation token for " + repository);
    }

    private static JsonNode fixture() throws IOException {
        final String override = System.getProperty("local.handoff");
        if (override != null && !override.isBlank()) {
            return MAPPER.readTree(Files.readString(Path.of(override)));
        }
        try (InputStream stream = GlobalTemplateCohortConnectedFlowTest.class.getResourceAsStream(FIXTURE)) {
            if (stream == null) {
                throw new IllegalStateException("the Practical produced handoff is missing from the test "
                        + "classpath at " + FIXTURE + "; the connected scenario cannot run without it");
            }
            return MAPPER.readTree(stream);
        }
    }

    private static byte[] decoded(final JsonNode material) {
        return Base64.getDecoder().decode(material.path("tarball_base64").asText());
    }

    private static List<String> textList(final JsonNode array) {
        final List<String> values = new ArrayList<>();
        for (final JsonNode value : array) {
            values.add(value.asText());
        }
        return values;
    }

    private static List<String> entryPaths(final byte[] tarGz) throws IOException {
        final List<String> paths = new ArrayList<>();
        try (InputStream gzip = new GzipCompressorInputStream(new ByteArrayInputStream(tarGz));
                TarArchiveInputStream tar = new TarArchiveInputStream(gzip)) {
            TarArchiveEntry entry = tar.getNextEntry();
            while (entry != null) {
                if (!entry.isDirectory()) {
                    paths.add(withoutRoot(entry.getName()));
                }
                entry = tar.getNextEntry();
            }
        }
        return paths;
    }

    private static String withoutRoot(final String name) {
        final int slash = name.indexOf('/');
        return slash < 0 ? name : name.substring(slash + 1);
    }

    private static String sha256(final byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (final NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 is required by the JDK", ex);
        }
    }

    /**
     * Replays the Practical produced handoff as the local fake platform: the
     * gateway, the installation-token route and the two GitHub repositories.
     * It never calls a real service, validates the real M2M contract instead of
     * echoing the handoff, and refuses a token bound to another repo.
     */
    private static final class FakePlatform implements AutoCloseable {

        /** Loopback HTTP server. */
        private final HttpServer server;

        /** Produced handoff being replayed. */
        private final JsonNode fixture;

        /** One recorded installation token per repository. */
        private final Map<String, String> tokenByRepository = new ConcurrentHashMap<>();

        /** Bearer actually presented on each tarball download. */
        private final Map<String, String> acceptedBearerByRepository = new ConcurrentHashMap<>();

        /** Repositories whose installation token was requested. */
        private final Set<String> requestedRepositories = ConcurrentHashMap.newKeySet();

        /** Organizations attached to service-token requests. */
        private final Set<UUID> requestedOrganizations = ConcurrentHashMap.newKeySet();

        /** Gateway client-credentials requests. */
        private final AtomicInteger gatewayRequests = new AtomicInteger();

        /** Installation-token requests. */
        private final AtomicInteger installationRequests = new AtomicInteger();

        /** Tarball requests refused because the bearer belonged to another repo. */
        private final AtomicInteger crossRepositoryRejections = new AtomicInteger();

        FakePlatform(final JsonNode handoff) throws IOException {
            this.fixture = handoff;
            for (final JsonNode record : handoff.path("installation_tokens")) {
                tokenByRepository.put(record.path("repository").asText(), record.path("token").asText());
            }
            this.server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            this.server.createContext("/api/users/public/auth/token", this::gateway);
            this.server.createContext(INSTALLATION_PATH, this::installationToken);
            this.server.createContext("/api/github/repos/", this::tarball);
            this.server.start();
        }

        String url() {
            return "http://127.0.0.1:" + this.server.getAddress().getPort();
        }

        private void gateway(final HttpExchange exchange) throws IOException {
            final JsonNode request = MAPPER.readTree(readBody(exchange));
            final JsonNode expected = this.fixture.path("gateway");
            final boolean valid = "client_credentials".equals(request.path("grant_type").asText())
                    && CONTRACT_CLIENT_ID.equals(request.path("client_id").asText())
                    && expected.path("client_secret").asText().equals(request.path("client_secret").asText())
                    && CONTRACT_AUDIENCE.equals(request.path("audience").asText())
                    && CONTRACT_SCOPE.equals(request.path("scope").asText());
            if (!valid) {
                empty(exchange, 401);
                return;
            }
            this.gatewayRequests.incrementAndGet();
            json(exchange, 200, Map.of("access_token", expected.path("access_token").asText(),
                    "expires_in", expected.path("expires_in").asLong()));
        }

        private void installationToken(final HttpExchange exchange) throws IOException {
            final String serviceToken = this.fixture.path("gateway").path("access_token").asText();
            if (!("Bearer " + serviceToken).equals(exchange.getRequestHeaders().getFirst("Authorization"))) {
                empty(exchange, 401);
                return;
            }
            final String repository = MAPPER.readTree(readBody(exchange)).path("repository").asText();
            final JsonNode record = recordOf(repository);
            if (record == null) {
                empty(exchange, 403);
                return;
            }
            this.installationRequests.incrementAndGet();
            this.requestedRepositories.add(repository);
            json(exchange, 200, Map.of("token", record.path("token").asText(),
                    "expires_at", record.path("expires_at").asText()));
        }

        private void tarball(final HttpExchange exchange) throws IOException {
            final String prefix = "/api/github/repos/";
            final String[] parts = exchange.getRequestURI().getPath().substring(prefix.length()).split("/");
            if (parts.length != 4 || !"tarball".equals(parts[2])) {
                empty(exchange, 404);
                return;
            }
            final String repository = parts[0] + "/" + parts[1];
            final String ref = parts[3];
            final JsonNode material = materialOf(repository);
            if (material == null || !ref.equals(refOf(repository))) {
                empty(exchange, 404);
                return;
            }
            final String expectedBearer = "Bearer " + this.tokenByRepository.get(repository);
            if (!expectedBearer.equals(exchange.getRequestHeaders().getFirst("Authorization"))) {
                this.crossRepositoryRejections.incrementAndGet();
                empty(exchange, 401);
                return;
            }
            this.acceptedBearerByRepository.put(repository, this.tokenByRepository.get(repository));
            binary(exchange, 200, decoded(material));
        }

        private JsonNode recordOf(final String repository) {
            for (final JsonNode record : this.fixture.path("installation_tokens")) {
                if (repository.equals(record.path("repository").asText())) {
                    return record;
                }
            }
            return null;
        }

        private JsonNode materialOf(final String repository) {
            if (repository.equals(this.fixture.path("cohort").path("source_repository").asText())) {
                return this.fixture.path("materials").path("source");
            }
            if (repository.equals(this.fixture.path("global").path("tests_repository").asText())) {
                return this.fixture.path("materials").path("tests");
            }
            return null;
        }

        private String refOf(final String repository) {
            if (repository.equals(this.fixture.path("cohort").path("source_repository").asText())) {
                return this.fixture.path("cohort").path("source_ref").asText();
            }
            return this.fixture.path("global").path("tests_ref").asText();
        }

        @Override
        public void close() {
            this.server.stop(0);
        }

        private static String readBody(final HttpExchange exchange) throws IOException {
            return new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        }

        private static void json(final HttpExchange exchange, final int status, final Map<String, Object> body)
                throws IOException {
            final byte[] payload = MAPPER.writeValueAsBytes(body);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, payload.length);
            write(exchange, payload);
        }

        private static void binary(final HttpExchange exchange, final int status, final byte[] payload)
                throws IOException {
            exchange.getResponseHeaders().add("Content-Type", "application/gzip");
            exchange.sendResponseHeaders(status, payload.length);
            write(exchange, payload);
        }

        private static void empty(final HttpExchange exchange, final int status) throws IOException {
            exchange.sendResponseHeaders(status, -1);
            exchange.close();
        }

        private static void write(final HttpExchange exchange, final byte[] payload) throws IOException {
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(payload);
            }
        }
    }
}
