package ar.edu.utn.frc.tup.p4.grading.adapter.github;

import ar.edu.utn.frc.tup.p4.authz.InvalidatableServiceTokenProvider;
import ar.edu.utn.frc.tup.p4.authz.ServiceTokenProvider;
import ar.edu.utn.frc.tup.p4.grading.domain.port.PermanentDownloadException;
import ar.edu.utn.frc.tup.p4.grading.domain.port.TransientDownloadException;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.Mockito.times;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class PracticalGitHubTokenProviderTest {

    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-10-24T12:00:00Z"), ZoneOffset.UTC);
    private static final String INSTALLATION_PATH =
            "/api/practical-challenge/workspace/github/installation-tokens";
    private static final UUID ORGANIZATION = UUID.fromString("22222222-2222-4222-8222-222222222222");
    private static final String SECRET_SENTINEL = "client-secret-value";
    private static final String REPO = "org-one/source";

    @Test
    void obtainsPracticalCredentialWithSharedProviderAndPersistedOrganization() throws IOException {
        try (FakePractical practical = new FakePractical()) {
            final ServiceTokenProvider tokens = mock(ServiceTokenProvider.class);
            when(tokens.token("practical-challenge-service", List.of("agreed.scope"), null, ORGANIZATION))
                    .thenReturn("service-token");
            final PracticalGitHubTokenProvider provider = provider(practical, tokens);

            assertThat(provider.tokenFor(ORGANIZATION, "org-one/source")).isEqualTo("github-token");

            verify(tokens).token("practical-challenge-service", List.of("agreed.scope"), null, ORGANIZATION);
            assertThat(practical.requests).hasValue(1);
            assertThat(practical.lastAuthorization.get()).isEqualTo("Bearer service-token");
            assertThat(practical.lastBody.get()).isEqualTo("{\"repository\":\"org-one/source\"}");
        }
    }

    @Test
    void refusesToMintServiceTokenWithoutPersistedOrganization() throws IOException {
        try (FakePractical practical = new FakePractical()) {
            final ServiceTokenProvider tokens = mock(ServiceTokenProvider.class);
            final PracticalGitHubTokenProvider provider = provider(practical, tokens);

            assertThatThrownBy(() -> provider.tokenFor("org-one/source"))
                    .isInstanceOf(PermanentDownloadException.class)
                    .hasMessageContaining("persisted organization");
            verifyNoInteractions(tokens);
            assertThat(practical.requests).hasValue(0);
        }
    }

    @Test
    void rejectsMultipleRepositoriesBeforeRequestingAnyCredential() throws IOException {
        try (FakePractical practical = new FakePractical()) {
            final ServiceTokenProvider tokens = mock(ServiceTokenProvider.class);
            final PracticalGitHubTokenProvider provider = provider(practical, tokens);

            assertThatThrownBy(() -> provider.tokenFor(ORGANIZATION, "org-one/source", "org-two/tests"))
                    .isInstanceOf(IllegalArgumentException.class);
            verifyNoInteractions(tokens);
            assertThat(practical.requests).hasValue(0);
        }
    }

    @Test
    void invalidatesTheServiceTokenAndRetriesOnceAfterARejection() throws IOException {
        try (FakePractical practical = new FakePractical()) {
            practical.rejectionsBeforeSuccess = 1;
            final InvalidatableServiceTokenProvider tokens = mock(InvalidatableServiceTokenProvider.class);
            when(tokens.token(any(), any(), any(), any())).thenReturn("stale-token", "fresh-token");

            assertThat(provider(practical, tokens).tokenFor(ORGANIZATION, REPO)).isEqualTo("github-token");

            verify(tokens).invalidate();
            verify(tokens, times(2)).token("practical-challenge-service", List.of("agreed.scope"), null,
                    ORGANIZATION);
            assertThat(practical.requests).hasValue(2);
            assertThat(practical.lastAuthorization.get()).isEqualTo("Bearer fresh-token");
        }
    }

    @Test
    void aSecondConsecutiveRejectionIsPermanent() throws IOException {
        try (FakePractical practical = new FakePractical()) {
            practical.status = 401;
            final InvalidatableServiceTokenProvider tokens = mock(InvalidatableServiceTokenProvider.class);
            when(tokens.token(any(), any(), any(), any())).thenReturn("service-token");

            assertThatThrownBy(() -> provider(practical, tokens).tokenFor(ORGANIZATION, REPO))
                    .isInstanceOf(PermanentDownloadException.class);

            verify(tokens).invalidate();
            assertThat(practical.requests).hasValue(2);
        }
    }

    @Test
    void aRejectionIsPermanentWithoutRetryWhenTheProviderCannotBeInvalidated() throws IOException {
        try (FakePractical practical = new FakePractical()) {
            practical.status = 401;
            final ServiceTokenProvider tokens = mock(ServiceTokenProvider.class);
            when(tokens.token(any(), any(), any(), any())).thenReturn("service-token");

            assertThatThrownBy(() -> provider(practical, tokens).tokenFor(ORGANIZATION, REPO))
                    .isInstanceOf(PermanentDownloadException.class);

            assertThat(practical.requests).hasValue(1);
        }
    }

    @ParameterizedTest
    @ValueSource(ints = {400, 403, 404})
    void rejectsUnknownOrForbiddenRepositoriesPermanently(final int status) throws IOException {
        try (FakePractical practical = new FakePractical()) {
            practical.status = status;

            assertThatThrownBy(() -> provider(practical, serviceTokens()).tokenFor(ORGANIZATION, REPO))
                    .isInstanceOf(PermanentDownloadException.class)
                    .hasMessage("Practical returned HTTP " + status + " for " + REPO);
            assertThat(practical.requests).hasValue(1);
        }
    }

    @ParameterizedTest
    @ValueSource(ints = {408, 429, 500, 503})
    void retriesPracticalFailuresCarryingTheStatusAndRetryAfter(final int status) throws IOException {
        try (FakePractical practical = new FakePractical()) {
            practical.status = status;
            practical.retryAfter = "9";

            assertThatThrownBy(() -> provider(practical, serviceTokens()).tokenFor(ORGANIZATION, REPO))
                    .isInstanceOfSatisfying(TransientDownloadException.class, failure -> {
                        assertThat(failure).hasMessage("Practical returned HTTP " + status + " for " + REPO);
                        assertThat(failure.getHttpStatusCode()).isEqualTo(status);
                        assertThat(failure.getRetryAfterSeconds()).isEqualTo(9L);
                    });
        }
    }

    @Test
    void treatsAnExpiredInstallationTokenAsTransient() throws IOException {
        try (FakePractical practical = new FakePractical()) {
            practical.body = "{\"token\":\"github-token\",\"expires_at\":\"2026-10-24T11:59:59Z\"}";

            assertThatThrownBy(() -> provider(practical, serviceTokens()).tokenFor(ORGANIZATION, REPO))
                    .isInstanceOf(TransientDownloadException.class);
        }
    }

    @Test
    void rejectsAnInvalidInstallationTokenExpiryPermanently() throws IOException {
        try (FakePractical practical = new FakePractical()) {
            practical.body = "{\"token\":\"github-token\",\"expires_at\":\"not-a-date\"}";

            assertThatThrownBy(() -> provider(practical, serviceTokens()).tokenFor(ORGANIZATION, REPO))
                    .isInstanceOf(PermanentDownloadException.class);
        }
    }

    @Test
    void rejectsAnEmptyInstallationTokenPermanently() throws IOException {
        try (FakePractical practical = new FakePractical()) {
            practical.body = "{\"token\":\"  \",\"expires_at\":\"2030-01-01T00:00:00Z\"}";

            assertThatThrownBy(() -> provider(practical, serviceTokens()).tokenFor(ORGANIZATION, REPO))
                    .isInstanceOf(PermanentDownloadException.class);
        }
    }

    @Test
    void malformedResponseWithSecretSentinelLeaksNothing() throws IOException {
        try (FakePractical practical = new FakePractical()) {
            practical.body = "not-json-" + SECRET_SENTINEL;

            final Throwable failure = catchThrowable(
                    () -> provider(practical, serviceTokens()).tokenFor(ORGANIZATION, REPO));

            assertThat(failure).isInstanceOf(PermanentDownloadException.class);
            Throwable current = failure;
            while (current != null) {
                assertThat(String.valueOf(current.getMessage())).doesNotContain(SECRET_SENTINEL);
                current = current.getCause();
            }
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"https://foreign.example/steal", "//foreign.example/steal"})
    void rejectsAForeignInstallationPathWithoutCallingIt(final String path) throws IOException {
        // The path is validated when the properties bind, so no provider can exist for a foreign origin and
        // the service token is never minted nor sent anywhere.
        try (FakePractical practical = new FakePractical()) {
            final ServiceTokenProvider tokens = mock(ServiceTokenProvider.class);

            assertThatThrownBy(() -> new PracticalGitHubTokenProvider(tokens,
                    new PracticalGitHubTokenProperties(true, practical.baseUrl(), "practical-challenge-service",
                            "agreed.scope", path, 2000L, true)))
                    .isInstanceOf(IllegalArgumentException.class);

            verifyNoInteractions(tokens);
            assertThat(practical.requests).hasValue(0);
        }
    }

    @Test
    void neverEchoesCredentialsInFailureMessages() throws IOException {
        try (FakePractical practical = new FakePractical()) {
            practical.status = 500;
            practical.body = "{\"error\":\"" + SECRET_SENTINEL + "\"}";

            assertThatThrownBy(() -> provider(practical, serviceTokens()).tokenFor(ORGANIZATION, REPO))
                    .hasMessageNotContaining(SECRET_SENTINEL)
                    .hasMessageNotContaining("service-token")
                    .hasMessageNotContaining("github-token");
        }
    }

    private static ServiceTokenProvider serviceTokens() {
        final ServiceTokenProvider tokens = mock(ServiceTokenProvider.class);
        when(tokens.token(any(), any(), any(), any())).thenReturn("service-token");
        return tokens;
    }

    private static PracticalGitHubTokenProvider provider(final FakePractical practical,
            final ServiceTokenProvider tokens) {
        final PracticalGitHubTokenProperties properties = new PracticalGitHubTokenProperties(
                true, practical.baseUrl(), "practical-challenge-service", "agreed.scope",
                INSTALLATION_PATH, 2000L, true);
        return new PracticalGitHubTokenProvider(tokens, properties, CLOCK,
                HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build());
    }

    private static final class FakePractical implements AutoCloseable {

        private final HttpServer server;
        private final AtomicInteger requests = new AtomicInteger();
        private final AtomicReference<String> lastBody = new AtomicReference<>();
        private final AtomicReference<String> lastAuthorization = new AtomicReference<>();
        private volatile int rejectionsBeforeSuccess;
        private volatile int status = 200;
        private volatile String retryAfter;
        private volatile String body;

        FakePractical() throws IOException {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext(INSTALLATION_PATH, this::installation);
            server.start();
        }

        String baseUrl() {
            return "http://127.0.0.1:" + server.getAddress().getPort();
        }

        @Override
        public void close() {
            server.stop(0);
        }

        private void installation(final HttpExchange exchange) throws IOException {
            requests.incrementAndGet();
            lastBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            lastAuthorization.set(exchange.getRequestHeaders().getFirst("Authorization"));
            int code = status;
            if (rejectionsBeforeSuccess > 0) {
                rejectionsBeforeSuccess--;
                code = 401;
            }
            final String payload = body != null ? body
                    : "{\"token\":\"github-token\",\"expires_at\":\"2030-01-01T00:00:00Z\"}";
            final byte[] response = payload.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            if (retryAfter != null) {
                exchange.getResponseHeaders().add("Retry-After", retryAfter);
            }
            exchange.sendResponseHeaders(code, response.length);
            exchange.getResponseBody().write(response);
            exchange.close();
        }
    }
}
