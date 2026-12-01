package ar.edu.utn.frc.tup.p4.agent.credential;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.p4.agent.config.AgentConfigException;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/** Each call asks GitHub for a NEW token with its own audience (HU-3.2-T2). */
@Timeout(30)
class GitHubActionsCredentialProviderTest {

    private static final String REQUEST_SECRET = "request-secret-xyz";

    private final List<String> queries = new CopyOnWriteArrayList<>();
    private final List<String> authorizations = new CopyOnWriteArrayList<>();
    private final AtomicInteger counter = new AtomicInteger();
    private volatile int status = 200;
    private volatile String bodyOverride;
    private final CountDownLatch releaseStalled = new CountDownLatch(1);
    private HttpServer server;

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/token", exchange -> {
            queries.add(exchange.getRequestURI().getRawQuery());
            authorizations.add(exchange.getRequestHeaders().getFirst("Authorization"));
            String body = bodyOverride != null ? bodyOverride : "{\"value\":\"jwt-" + counter.incrementAndGet() + "\"}";
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Location", "/token");
            exchange.sendResponseHeaders(status, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.createContext("/stalled", exchange -> {
            // Headers and a first chunk go out at once; the rest of the body never comes.
            exchange.sendResponseHeaders(200, 100);
            OutputStream out = exchange.getResponseBody();
            out.write("{\"value\":".getBytes(StandardCharsets.UTF_8));
            out.flush();
            try {
                releaseStalled.await(20, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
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

    private URI endpoint(String query) {
        return URI.create("http://localhost:" + server.getAddress().getPort() + "/token" + query);
    }

    private GitHubActionsCredentialProvider provider(String query, String audience) {
        return new GitHubActionsCredentialProvider(HttpClient.newHttpClient(), endpoint(query), REQUEST_SECRET,
                audience);
    }

    @Test
    void sendsTheEncodedAudienceAppendedToTheExistingQuery() throws Exception {
        provider("?api-version=2.0", "sandbox grader&x").token();

        assertThat(queries).containsExactly("api-version=2.0&audience=sandbox+grader%26x");
    }

    @Test
    void startsTheQueryWhenTheUrlHasNone() throws Exception {
        provider("", GitHubActionsCredentialProvider.DEFAULT_AUDIENCE).token();

        assertThat(queries).containsExactly("audience=sandbox-grader");
    }

    @Test
    void sendsTheRequestTokenAsBearer() throws Exception {
        provider("", "aud").token();

        assertThat(authorizations).containsExactly("Bearer " + REQUEST_SECRET);
    }

    @Test
    void everyCallGetsADifferentTokenAndNothingIsCached() throws Exception {
        GitHubActionsCredentialProvider provider = provider("", "aud");

        BearerToken first = provider.token();
        BearerToken second = provider.token();

        assertThat(first.value()).isEqualTo("jwt-1");
        assertThat(second.value()).isEqualTo("jwt-2");
        assertThat(queries).hasSize(2);
    }

    @Test
    void theTokenHolderIsRedactedInToString() throws Exception {
        BearerToken token = provider("", "aud").token();

        assertThat(token.toString()).doesNotContain("jwt-1").contains("REDACTED");
    }

    @Test
    void aRejectedRequestReportsTheStatusWithoutTheBodyOrSecrets() {
        status = 401;
        bodyOverride = "{\"value\":\"leaky-token\",\"error\":\"leaky-body\"}";

        assertThatThrownBy(() -> provider("", "aud").token())
                .isInstanceOf(CredentialException.class)
                .hasMessageContaining("401")
                .hasMessageNotContaining("leaky")
                .hasMessageNotContaining(REQUEST_SECRET);
    }

    @Test
    void aServerErrorReportsTheStatus() {
        status = 500;

        assertThatThrownBy(() -> provider("", "aud").token())
                .isInstanceOf(CredentialException.class)
                .hasMessageContaining("500");
    }

    @Test
    void forbiddenAndRateLimitedReportTheStatus() {
        for (int code : List.of(403, 429)) {
            status = code;

            assertThatThrownBy(() -> provider("", "aud").token())
                    .as("status %d", code)
                    .isInstanceOf(CredentialException.class)
                    .hasMessageContaining(String.valueOf(code));
        }
    }

    @Test
    void aRedirectIsNotFollowedSoTheBearerStaysOnTheEndpoint() throws Exception {
        status = 302;
        Map<String, String> env = Map.of(
                GitHubActionsCredentialProvider.REQUEST_URL_VARIABLE, endpoint("").toString(),
                GitHubActionsCredentialProvider.REQUEST_TOKEN_VARIABLE, REQUEST_SECRET);
        GitHubActionsCredentialProvider provider = GitHubActionsCredentialProvider.fromEnvironment(env::get);

        assertThatThrownBy(provider::token)
                .isInstanceOf(CredentialException.class)
                .hasMessageContaining("302");
        assertThat(queries).hasSize(1);
    }

    @Test
    void aBodyThatStopsMidwayTimesOutInsteadOfHanging() {
        GitHubActionsCredentialProvider provider = new GitHubActionsCredentialProvider(HttpClient.newHttpClient(),
                URI.create("http://localhost:" + server.getAddress().getPort() + "/stalled"), REQUEST_SECRET, "aud")
                .withDeadline(Duration.ofMillis(300));
        long start = System.nanoTime();

        assertThatThrownBy(provider::token)
                .isInstanceOf(CredentialException.class)
                .hasMessageContaining("timed out");
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(5));
    }

    @Test
    void aBodyOverTheLimitIsRejectedNotCut() {
        bodyOverride = "{\"value\":\"" + "x".repeat(70 * 1024) + "\"}";

        assertThatThrownBy(() -> provider("", "aud").token())
                .isInstanceOf(CredentialException.class)
                .hasMessageContaining("IOException")
                .hasMessageNotContaining("xxxx");
    }

    @Test
    void aRequestTokenWithControlCharactersIsRefusedWithoutEchoingIt() {
        assertThatThrownBy(() -> new GitHubActionsCredentialProvider(HttpClient.newHttpClient(), endpoint(""),
                REQUEST_SECRET + "\nX-Injected: 1", "aud"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageNotContaining(REQUEST_SECRET);
    }

    @Test
    void malformedJsonIsAnErrorThatDoesNotQuoteTheBody() {
        bodyOverride = "not json at all {leaky";

        assertThatThrownBy(() -> provider("", "aud").token())
                .isInstanceOf(CredentialException.class)
                .hasMessageNotContaining("leaky");
    }

    @Test
    void missingBlankOrNonTextValueIsAnError() {
        for (String body : List.of("{}", "{\"value\":\"  \"}", "{\"value\":null}", "{\"value\":42}", "[]", "")) {
            bodyOverride = body;

            assertThatThrownBy(() -> provider("", "aud").token())
                    .as("body %s", body)
                    .isInstanceOf(CredentialException.class);
        }
    }

    @Test
    void anUnreachableEndpointIsAnIoError() {
        int port = server.getAddress().getPort();
        server.stop(0);
        GitHubActionsCredentialProvider provider = new GitHubActionsCredentialProvider(HttpClient.newHttpClient(),
                URI.create("http://localhost:" + port + "/token"), REQUEST_SECRET, "aud");

        assertThatThrownBy(provider::token)
                .isInstanceOf(CredentialException.class)
                .hasMessageNotContaining(REQUEST_SECRET);
    }

    @Test
    void anInterruptionRestoresTheInterruptFlag() {
        Thread.currentThread().interrupt();
        try {
            assertThatThrownBy(() -> provider("", "aud").token()).isInstanceOf(CredentialException.class);
            assertThat(Thread.currentThread().isInterrupted()).isTrue();
        } finally {
            Thread.interrupted();
        }
    }

    @Test
    void fromEnvironmentUsesTheDefaultAudience() throws Exception {
        Map<String, String> env = Map.of(
                GitHubActionsCredentialProvider.REQUEST_URL_VARIABLE, endpoint("?api-version=2.0").toString(),
                GitHubActionsCredentialProvider.REQUEST_TOKEN_VARIABLE, REQUEST_SECRET);

        GitHubActionsCredentialProvider.fromEnvironment(env::get).token();

        assertThat(queries).containsExactly("api-version=2.0&audience=sandbox-grader");
    }

    @Test
    void fromEnvironmentNamesTheMissingVariable() {
        Map<String, String> noUrl = Map.of(GitHubActionsCredentialProvider.REQUEST_TOKEN_VARIABLE, REQUEST_SECRET);
        Map<String, String> noToken = Map.of(GitHubActionsCredentialProvider.REQUEST_URL_VARIABLE,
                "https://actions.example.org/t");

        assertThatThrownBy(() -> GitHubActionsCredentialProvider.fromEnvironment(noUrl::get))
                .isInstanceOf(AgentConfigException.class)
                .hasMessageContaining("ACTIONS_ID_TOKEN_REQUEST_URL");
        assertThatThrownBy(() -> GitHubActionsCredentialProvider.fromEnvironment(noToken::get))
                .isInstanceOf(AgentConfigException.class)
                .hasMessageContaining("ACTIONS_ID_TOKEN_REQUEST_TOKEN");
    }

    @Test
    void fromEnvironmentRefusesPlainHttpOnARemoteHost() {
        Map<String, String> env = Map.of(
                GitHubActionsCredentialProvider.REQUEST_URL_VARIABLE, "http://actions.example.org/t",
                GitHubActionsCredentialProvider.REQUEST_TOKEN_VARIABLE, REQUEST_SECRET);

        assertThatThrownBy(() -> GitHubActionsCredentialProvider.fromEnvironment(env::get))
                .isInstanceOf(AgentConfigException.class)
                .hasMessageNotContaining(REQUEST_SECRET);
    }
}
