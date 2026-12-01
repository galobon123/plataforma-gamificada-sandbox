package ar.edu.utn.frc.tup.p4.grading.adapter.github;

import ar.edu.utn.frc.tup.p4.grading.adapter.github.GitHubContentsClientHttp.Response;
import ar.edu.utn.frc.tup.p4.executions.domain.RepoRef;
import ar.edu.utn.frc.tup.p4.grading.domain.port.GitHubTokenProvider;
import ar.edu.utn.frc.tup.p4.grading.domain.port.PermanentDownloadException;
import ar.edu.utn.frc.tup.p4.grading.domain.port.TransientDownloadException;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/** Behavior of the real GitHub tarball client. */
class GitHubContentsClientHttpTest {

    private static final String SHA = "3f9a1c2e3f9a1c2e3f9a1c2e3f9a1c2e3f9a1c2e";
    private static final String REPO = "tpi-org/alumno-123-ej4";
    private static final long LIMIT_BYTES = 1024 * 1024;

    private static RepoRef ref() {
        return new RepoRef(REPO, SHA);
    }

    private static GitHubContentsClientHttp client(final long limit,
            final GitHubTokenProvider tokens, final GitHubContentsClientHttp.TarballHttpReader reader) {
        return new GitHubContentsClientHttp("https://api.github.com", limit,
                Duration.ofSeconds(5), tokens, reader);
    }

    private static GitHubContentsClientHttp client(final GitHubTokenProvider tokens,
            final GitHubContentsClientHttp.TarballHttpReader reader) {
        return client(LIMIT_BYTES, tokens, reader);
    }

    /**
     * The local test server speaks plain http, so the client has to opt in.
     *
     * @param baseUri the local test server base URL
     * @param sizeLimit the largest tarball accepted, in bytes
     * @param timeout the timeout of the whole download
     * @return a client that accepts the insecure local test server
     */
    private static GitHubContentsClientHttp localClient(final String baseUri, final long sizeLimit,
            final Duration timeout) {
        return new GitHubContentsClientHttp(baseUri, sizeLimit, timeout, new FakeGitHubTokenProvider(),
                null, true);
    }

    @Test
    void okResponseReturnsTheTarballBytes() {
        final byte[] expected = "tarball-bytes".getBytes(StandardCharsets.UTF_8);
        final GitHubContentsClientHttp client = client(new FakeGitHubTokenProvider(),
                (uri, token) -> new Response(200, expected));

        assertArrayEquals(expected, client.fetchTarball(ref()));
    }

    @Test
    void requestsTheTokenForTheDownloadedRepo() {
        final FakeGitHubTokenProvider tokens = new FakeGitHubTokenProvider();
        final GitHubContentsClientHttp client = client(tokens,
                (uri, token) -> new Response(200, new byte[]{1}));

        client.fetchTarball(ref());

        assertThat(tokens.requestedRepos()).isEqualTo(List.of(List.of(REPO)));
    }

    @Test
    void asksForADistinctTokenForEachRepository() {
        final List<String> tokensSeen = new java.util.ArrayList<>();
        final GitHubTokenProvider perRepo = repos -> "token-" + repos[0];
        final GitHubContentsClientHttp client = client(perRepo, (uri, token) -> {
            tokensSeen.add(token);
            return new Response(200, new byte[]{1});
        });

        client.fetchTarball(ref());
        client.fetchTarball(new RepoRef("other-org/private-tests", SHA));

        assertThat(tokensSeen).containsExactly("token-" + REPO, "token-other-org/private-tests");
    }

    @Test
    void buildsTheTarballUrlFromRepoAndSha() {
        final AtomicReference<URI> requested = new AtomicReference<>();
        final GitHubContentsClientHttp client = client(new FakeGitHubTokenProvider(),
                (uri, token) -> {
                    requested.set(uri);
                    return new Response(200, new byte[]{1});
                });

        client.fetchTarball(ref());

        assertThat(requested.get().toString())
                .isEqualTo("https://api.github.com/repos/" + REPO + "/tarball/" + SHA);
    }

    @Test
    void preservesTheBasePathOfTheApiRoot() {
        final AtomicReference<URI> requested = new AtomicReference<>();
        final GitHubContentsClientHttp client = new GitHubContentsClientHttp(
                "https://ghes.example/api/v3", LIMIT_BYTES, Duration.ofSeconds(5),
                new FakeGitHubTokenProvider(),
                (uri, token) -> {
                    requested.set(uri);
                    return new Response(200, new byte[]{1});
                });

        client.fetchTarball(ref());

        assertThat(requested.get().toString())
                .isEqualTo("https://ghes.example/api/v3/repos/" + REPO + "/tarball/" + SHA);
    }

    @Test
    void invalidRepoCharactersArePermanent() {
        final GitHubContentsClientHttp client = new GitHubContentsClientHttp(
                "https://api.github.com", LIMIT_BYTES, Duration.ofSeconds(5),
                new FakeGitHubTokenProvider(),
                (uri, token) -> {
                    throw new AssertionError("the reader must not be reached");
                });

        assertThatThrownBy(() -> client.fetchTarball(new RepoRef("tpi org/alumno-123-ej4", SHA)))
                .isInstanceOf(PermanentDownloadException.class);
    }

    @Test
    void invalidTokenRequestIsPermanent() {
        final GitHubTokenProvider failing = repos -> {
            throw new IllegalArgumentException("boom");
        };
        final GitHubContentsClientHttp client = new GitHubContentsClientHttp(
                "https://api.github.com", LIMIT_BYTES, Duration.ofSeconds(5), failing,
                (uri, token) -> {
                    throw new AssertionError("the reader must not be reached");
                });

        assertThatThrownBy(() -> client.fetchTarball(ref()))
                .isInstanceOf(PermanentDownloadException.class);
    }

    @Test
    void rateLimitIsTransient() {
        final GitHubContentsClientHttp client = client(new FakeGitHubTokenProvider(),
                (uri, token) -> new Response(429, new byte[0]));

        assertThatThrownBy(() -> client.fetchTarball(ref()))
                .isInstanceOfSatisfying(TransientDownloadException.class, exception -> {
                    assertEquals(429, exception.getHttpStatusCode());
                    assertNull(exception.getRetryAfterSeconds());
                })
                .hasMessageContaining("429");
    }

    @Test
    void serverErrorIsTransient() {
        final GitHubContentsClientHttp client = client(new FakeGitHubTokenProvider(),
                (uri, token) -> new Response(503, new byte[0]));

        assertThatThrownBy(() -> client.fetchTarball(ref()))
                .isInstanceOfSatisfying(TransientDownloadException.class, exception -> {
                    assertEquals(503, exception.getHttpStatusCode());
                    assertNull(exception.getRetryAfterSeconds());
                })
                .hasMessageContaining("503");
    }

    @Test
    void notFoundIsPermanent() {
        final GitHubContentsClientHttp client = client(new FakeGitHubTokenProvider(),
                (uri, token) -> new Response(404, new byte[0]));

        assertThatThrownBy(() -> client.fetchTarball(ref()))
                .isInstanceOf(PermanentDownloadException.class)
                .hasMessageContaining("404");
    }

    @Test
    void forbiddenIsPermanent() {
        final GitHubContentsClientHttp client = client(new FakeGitHubTokenProvider(),
                (uri, token) -> new Response(403, new byte[0]));

        assertThatThrownBy(() -> client.fetchTarball(ref()))
                .isInstanceOf(PermanentDownloadException.class)
                .hasMessageContaining("403");
    }

    @Test
    void oversizedTarballIsPermanent() {
        final byte[] overLimit = new byte[17];
        final GitHubContentsClientHttp client = client(16, new FakeGitHubTokenProvider(),
                (uri, token) -> new Response(200, overLimit));

        assertThatThrownBy(() -> client.fetchTarball(ref()))
                .isInstanceOf(PermanentDownloadException.class)
                .hasMessageContaining("limit");
    }

    @Test
    void networkFailureIsTransient() {
        final GitHubContentsClientHttp client = client(new FakeGitHubTokenProvider(),
                (uri, token) -> {
                    throw new IOException("network down");
                });

        assertThatThrownBy(() -> client.fetchTarball(ref()))
                .isInstanceOfSatisfying(TransientDownloadException.class, exception -> {
                    assertEquals(0, exception.getHttpStatusCode());
                    assertNull(exception.getRetryAfterSeconds());
                });
    }

    @Test
    void defaultReaderSendsTheBearerTokenAndReturnsTheBody() throws Exception {
        final AtomicReference<String> auth = new AtomicReference<>();
        final HttpServer server = HttpServer.create(new InetSocketAddress(0), 0);
        server.createContext("/repos/" + REPO + "/tarball/" + SHA, exchange -> {
            auth.set(exchange.getRequestHeaders().getFirst("Authorization"));
            final byte[] body = "tarball".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            try (var output = exchange.getResponseBody()) {
                output.write(body);
            }
        });
        server.start();
        try {
            final int port = server.getAddress().getPort();
            final GitHubContentsClientHttp client = localClient(
                    "http://localhost:" + port, LIMIT_BYTES, Duration.ofSeconds(5));

            final byte[] body = client.fetchTarball(ref());

            assertArrayEquals("tarball".getBytes(StandardCharsets.UTF_8), body);
            assertThat(auth.get()).isEqualTo("Bearer fake-token");
        } finally {
            server.stop(0);
        }
    }

    @Test
    void defaultReaderFollowsTheRedirectOfTheTarballEndpoint() throws Exception {
        final HttpServer server = HttpServer.create(new InetSocketAddress(0), 0);
        server.createContext("/codeload", exchange -> {
            final byte[] body = "redirected-tarball".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            try (var output = exchange.getResponseBody()) {
                output.write(body);
            }
        });
        server.createContext("/repos/" + REPO + "/tarball/" + SHA, exchange -> {
            exchange.getResponseHeaders().set("Location", "http://localhost:"
                    + server.getAddress().getPort() + "/codeload");
            exchange.sendResponseHeaders(302, -1);
        });
        server.start();
        try {
            final int port = server.getAddress().getPort();
            final GitHubContentsClientHttp client = localClient(
                    "http://localhost:" + port, LIMIT_BYTES, Duration.ofSeconds(5));

            final byte[] body = client.fetchTarball(ref());

            assertArrayEquals("redirected-tarball".getBytes(StandardCharsets.UTF_8), body);
        } finally {
            server.stop(0);
        }
    }

    @Test
    void defaultReaderRejectsOversizedBodies() throws Exception {
        final HttpServer server = HttpServer.create(new InetSocketAddress(0), 0);
        server.createContext("/repos/" + REPO + "/tarball/" + SHA, exchange -> {
            final byte[] body = new byte[2048];
            java.util.Arrays.fill(body, (byte) 'A');
            exchange.sendResponseHeaders(200, body.length);
            try (var output = exchange.getResponseBody()) {
                output.write(body);
            }
        });
        server.start();
        try {
            final int port = server.getAddress().getPort();
            final GitHubContentsClientHttp client = localClient(
                    "http://localhost:" + port, 1024, Duration.ofSeconds(5));

            assertThatThrownBy(() -> client.fetchTarball(ref()))
                    .isInstanceOf(PermanentDownloadException.class);
        } finally {
            server.stop(0);
        }
    }

    @Test
    void emptyTarballIsPermanent() {
        final GitHubContentsClientHttp client = client(new FakeGitHubTokenProvider(),
                (uri, token) -> new Response(200, new byte[0]));

        assertThatThrownBy(() -> client.fetchTarball(ref()))
                .isInstanceOf(PermanentDownloadException.class)
                .hasMessageContaining("empty");
    }

    @Test
    void missingTokenIsPermanent() {
        final GitHubContentsClientHttp client = client(repos -> null,
                (uri, token) -> {
                    throw new AssertionError("the reader must not be reached");
                });

        assertThatThrownBy(() -> client.fetchTarball(ref()))
                .isInstanceOf(PermanentDownloadException.class)
                .hasMessageContaining("credential");
    }

    @Test
    void errorsFromTheReaderAreNotSwallowed() {
        final GitHubContentsClientHttp client = client(new FakeGitHubTokenProvider(),
                (uri, token) -> {
                    throw new OutOfMemoryError("boom");
                });

        assertThatThrownBy(() -> client.fetchTarball(ref()))
                .isInstanceOf(OutOfMemoryError.class);
    }

    @Test
    void forbiddenWithRetryAfterIsTransient() {
        final GitHubContentsClientHttp client = client(new FakeGitHubTokenProvider(),
                (uri, token) -> new Response(403, new byte[0],
                        Map.of("Retry-After", List.of("1"))));

        assertThatThrownBy(() -> client.fetchTarball(ref()))
                .isInstanceOfSatisfying(TransientDownloadException.class, exception -> {
                    assertEquals(403, exception.getHttpStatusCode());
                    assertEquals(1L, exception.getRetryAfterSeconds());
                })
                .hasMessageContaining("403");
    }

    @Test
    void forbiddenWithDepletedRateLimitIsTransient() {
        final GitHubContentsClientHttp client = client(new FakeGitHubTokenProvider(),
                (uri, token) -> new Response(403, new byte[0],
                        Map.of("X-Ratelimit-Remaining", List.of("0"))));

        assertThatThrownBy(() -> client.fetchTarball(ref()))
                .isInstanceOfSatisfying(TransientDownloadException.class, exception -> {
                    assertEquals(403, exception.getHttpStatusCode());
                    assertNull(exception.getRetryAfterSeconds());
                })
                .hasMessageContaining("403");
    }

    @Test
    void repoWithPathTraversalIsPermanent() {
        final GitHubContentsClientHttp client = new GitHubContentsClientHttp(
                "https://api.github.com", LIMIT_BYTES, Duration.ofSeconds(5),
                new FakeGitHubTokenProvider(),
                (uri, token) -> {
                    throw new AssertionError("the reader must not be reached");
                });

        assertThatThrownBy(() -> client.fetchTarball(new RepoRef("tpi-org/../repo", SHA)))
                .isInstanceOf(PermanentDownloadException.class);
    }

    @Test
    void shaWithPathTraversalIsPermanent() {
        final GitHubContentsClientHttp client = new GitHubContentsClientHttp(
                "https://api.github.com", LIMIT_BYTES, Duration.ofSeconds(5),
                new FakeGitHubTokenProvider(),
                (uri, token) -> {
                    throw new AssertionError("the reader must not be reached");
                });

        assertThatThrownBy(() -> client.fetchTarball(new RepoRef(REPO, "../master")))
                .isInstanceOf(PermanentDownloadException.class);
    }

    @Test
    void unsupportedBaseUriSchemeIsRejected() {
        assertThatThrownBy(() -> new GitHubContentsClientHttp(
                "ftp://example.org", LIMIT_BYTES, Duration.ofSeconds(5),
                new FakeGitHubTokenProvider(),
                (uri, token) -> new Response(200, new byte[]{1})))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void insecureBaseUriIsRejectedWithoutTheOptIn() {
        assertThatThrownBy(() -> new GitHubContentsClientHttp(
                "http://ghe.example.edu/api/v3", LIMIT_BYTES, Duration.ofSeconds(5),
                new FakeGitHubTokenProvider(),
                (uri, token) -> new Response(200, new byte[]{1}), false))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void insecureBaseUriIsAcceptedWithTheOptIn() {
        final AtomicReference<URI> requested = new AtomicReference<>();
        final GitHubContentsClientHttp client = new GitHubContentsClientHttp(
                "http://ghe.example.edu/api/v3", LIMIT_BYTES, Duration.ofSeconds(5),
                new FakeGitHubTokenProvider(),
                (uri, token) -> {
                    requested.set(uri);
                    return new Response(200, "tarball".getBytes(StandardCharsets.UTF_8));
                }, true);

        client.fetchTarball(ref());

        assertThat(requested.get().toString())
                .isEqualTo("http://ghe.example.edu/api/v3/repos/" + REPO + "/tarball/" + SHA);
    }

    @Test
    void baseUriWithQueryIsRejected() {
        assertThatThrownBy(() -> new GitHubContentsClientHttp(
                "https://api.github.com?page=1", LIMIT_BYTES, Duration.ofSeconds(5),
                new FakeGitHubTokenProvider(),
                (uri, token) -> new Response(200, new byte[]{1})))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void baseUriWithFragmentIsRejected() {
        assertThatThrownBy(() -> new GitHubContentsClientHttp(
                "https://api.github.com#sec", LIMIT_BYTES, Duration.ofSeconds(5),
                new FakeGitHubTokenProvider(),
                (uri, token) -> new Response(200, new byte[]{1})))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void defaultReaderDropsTheTokenOnCrossHostRedirects() throws Exception {
        final AtomicReference<String> redirectedAuth = new AtomicReference<>();
        final AtomicReference<String> apiAccept = new AtomicReference<>();
        final AtomicReference<String> redirectedAccept = new AtomicReference<>();
        final HttpServer codeload = HttpServer.create(new InetSocketAddress(0), 0);
        codeload.createContext("/download", exchange -> {
            redirectedAuth.set(exchange.getRequestHeaders().getFirst("Authorization"));
            redirectedAccept.set(exchange.getRequestHeaders().getFirst("Accept"));
            final byte[] body = "redirected-tarball".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            try (var output = exchange.getResponseBody()) {
                output.write(body);
            }
        });
        final HttpServer api = HttpServer.create(new InetSocketAddress(0), 0);
        api.createContext("/repos/" + REPO + "/tarball/" + SHA, exchange -> {
            apiAccept.set(exchange.getRequestHeaders().getFirst("Accept"));
            exchange.getResponseHeaders().set("Location",
                    "http://127.0.0.2:" + codeload.getAddress().getPort() + "/download");
            exchange.sendResponseHeaders(302, -1);
        });
        api.start();
        codeload.start();
        try {
            final int port = api.getAddress().getPort();
            final GitHubContentsClientHttp client = localClient(
                    "http://localhost:" + port, LIMIT_BYTES, Duration.ofSeconds(5));

            final byte[] body = client.fetchTarball(ref());

            assertArrayEquals("redirected-tarball".getBytes(StandardCharsets.UTF_8), body);
            assertThat(redirectedAuth.get()).isNull();
            assertThat(apiAccept.get()).isEqualTo("application/vnd.github+json");
            assertThat(redirectedAccept.get()).isEqualTo("application/octet-stream");
        } finally {
            codeload.stop(0);
            api.stop(0);
        }
    }

    @Test
    void defaultReaderKeepsTheTokenOnSameHostRedirects() throws Exception {
        final AtomicReference<String> redirectedAuth = new AtomicReference<>();
        final AtomicReference<String> redirectedAccept = new AtomicReference<>();
        final HttpServer server = HttpServer.create(new InetSocketAddress(0), 0);
        server.createContext("/repositories/42/tarball/" + SHA, exchange -> {
            redirectedAuth.set(exchange.getRequestHeaders().getFirst("Authorization"));
            redirectedAccept.set(exchange.getRequestHeaders().getFirst("Accept"));
            final byte[] body = "renamed-repo-tarball".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            try (var output = exchange.getResponseBody()) {
                output.write(body);
            }
        });
        server.createContext("/repos/" + REPO + "/tarball/" + SHA, exchange -> {
            exchange.getResponseHeaders().set("Location", "http://localhost:"
                    + server.getAddress().getPort() + "/repositories/42/tarball/" + SHA);
            exchange.sendResponseHeaders(301, -1);
        });
        server.start();
        try {
            final int port = server.getAddress().getPort();
            final GitHubContentsClientHttp client = localClient(
                    "http://localhost:" + port, LIMIT_BYTES, Duration.ofSeconds(5));

            final byte[] body = client.fetchTarball(ref());

            assertArrayEquals("renamed-repo-tarball".getBytes(StandardCharsets.UTF_8), body);
            assertThat(redirectedAuth.get()).isEqualTo("Bearer fake-token");
            assertThat(redirectedAccept.get()).isEqualTo("application/vnd.github+json");
        } finally {
            server.stop(0);
        }
    }

    @Test
    void defaultReaderFollowsASameHostRedirectThenACrossHostRedirect() throws Exception {
        final AtomicReference<String> codeloadAuth = new AtomicReference<>();
        final AtomicReference<String> codeloadAccept = new AtomicReference<>();
        final HttpServer codeload = HttpServer.create(new InetSocketAddress(0), 0);
        codeload.createContext("/download", exchange -> {
            codeloadAuth.set(exchange.getRequestHeaders().getFirst("Authorization"));
            codeloadAccept.set(exchange.getRequestHeaders().getFirst("Accept"));
            final byte[] body = "chained-tarball".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            try (var output = exchange.getResponseBody()) {
                output.write(body);
            }
        });
        final HttpServer api = HttpServer.create(new InetSocketAddress(0), 0);
        api.createContext("/repos/" + REPO + "/tarball/" + SHA, exchange -> {
            exchange.getResponseHeaders().set("Location", "http://localhost:"
                    + api.getAddress().getPort() + "/repositories/42/tarball/" + SHA);
            exchange.sendResponseHeaders(301, -1);
        });
        api.createContext("/repositories/42/tarball/" + SHA, exchange -> {
            exchange.getResponseHeaders().set("Location",
                    "http://127.0.0.2:" + codeload.getAddress().getPort() + "/download");
            exchange.sendResponseHeaders(302, -1);
        });
        api.start();
        codeload.start();
        try {
            final int port = api.getAddress().getPort();
            final GitHubContentsClientHttp client = localClient(
                    "http://localhost:" + port, LIMIT_BYTES, Duration.ofSeconds(5));

            final byte[] body = client.fetchTarball(ref());

            assertArrayEquals("chained-tarball".getBytes(StandardCharsets.UTF_8), body);
            assertThat(codeloadAuth.get()).isNull();
            assertThat(codeloadAccept.get()).isEqualTo("application/octet-stream");
        } finally {
            codeload.stop(0);
            api.stop(0);
        }
    }

    @Test
    void defaultReaderResolvesARelativeLocation() throws Exception {
        final HttpServer server = HttpServer.create(new InetSocketAddress(0), 0);
        server.createContext("/repositories/42/tarball/" + SHA, exchange -> {
            final byte[] body = "relative-tarball".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            try (var output = exchange.getResponseBody()) {
                output.write(body);
            }
        });
        server.createContext("/repos/" + REPO + "/tarball/" + SHA, exchange -> {
            exchange.getResponseHeaders().set("Location", "/repositories/42/tarball/" + SHA);
            exchange.sendResponseHeaders(301, -1);
        });
        server.start();
        try {
            final int port = server.getAddress().getPort();
            final GitHubContentsClientHttp client = localClient(
                    "http://localhost:" + port, LIMIT_BYTES, Duration.ofSeconds(5));

            final byte[] body = client.fetchTarball(ref());

            assertArrayEquals("relative-tarball".getBytes(StandardCharsets.UTF_8), body);
        } finally {
            server.stop(0);
        }
    }

    /**
     * RFC 9110 resolves a relative Location against the request that got it, not
     * against the first one: here {@code second} must stay on codeload.
     */
    @Test
    void defaultReaderResolvesARelativeLocationAgainstTheHopThatSentIt() throws Exception {
        final AtomicReference<String> secondAuth = new AtomicReference<>();
        final HttpServer codeload = HttpServer.create(new InetSocketAddress(0), 0);
        codeload.createContext("/a/first", exchange -> {
            exchange.getResponseHeaders().set("Location", "second");
            exchange.sendResponseHeaders(302, -1);
        });
        codeload.createContext("/a/second", exchange -> {
            secondAuth.set(exchange.getRequestHeaders().getFirst("Authorization"));
            final byte[] body = "second-hop-tarball".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            try (var output = exchange.getResponseBody()) {
                output.write(body);
            }
        });
        final HttpServer api = HttpServer.create(new InetSocketAddress(0), 0);
        api.createContext("/repos/" + REPO + "/tarball/" + SHA, exchange -> {
            exchange.getResponseHeaders().set("Location",
                    "http://127.0.0.2:" + codeload.getAddress().getPort() + "/a/first");
            exchange.sendResponseHeaders(302, -1);
        });
        api.start();
        codeload.start();
        try {
            final int port = api.getAddress().getPort();
            final GitHubContentsClientHttp client = localClient(
                    "http://localhost:" + port, LIMIT_BYTES, Duration.ofSeconds(5));

            final byte[] body = client.fetchTarball(ref());

            assertArrayEquals("second-hop-tarball".getBytes(StandardCharsets.UTF_8), body);
            assertThat(secondAuth.get()).isNull();
        } finally {
            codeload.stop(0);
            api.stop(0);
        }
    }

    @Test
    void defaultReaderGivesUpAfterTooManyRedirects() throws Exception {
        final HttpServer server = HttpServer.create(new InetSocketAddress(0), 0);
        server.createContext("/", exchange -> {
            exchange.getResponseHeaders().set("Location", "/loop");
            exchange.sendResponseHeaders(302, -1);
        });
        server.start();
        try {
            final int port = server.getAddress().getPort();
            final GitHubContentsClientHttp client = localClient(
                    "http://localhost:" + port, LIMIT_BYTES, Duration.ofSeconds(5));

            assertThatThrownBy(() -> client.fetchTarball(ref()))
                    .isInstanceOf(PermanentDownloadException.class)
                    .hasMessageContaining("too many redirects");
        } finally {
            server.stop(0);
        }
    }

    @Test
    void defaultReaderAbortsOversizedChunkedBodies() throws Exception {
        final HttpServer server = HttpServer.create(new InetSocketAddress(0), 0);
        server.createContext("/repos/" + REPO + "/tarball/" + SHA, exchange -> {
            exchange.sendResponseHeaders(200, 0);
            final byte[] chunk = new byte[256];
            java.util.Arrays.fill(chunk, (byte) 'A');
            try (var output = exchange.getResponseBody()) {
                for (int i = 0; i < 32; i++) {
                    output.write(chunk);
                }
            }
        });
        server.start();
        try {
            final int port = server.getAddress().getPort();
            final GitHubContentsClientHttp client = localClient(
                    "http://localhost:" + port, 1024, Duration.ofSeconds(5));

            assertThatThrownBy(() -> client.fetchTarball(ref()))
                    .isInstanceOf(PermanentDownloadException.class);
        } finally {
            server.stop(0);
        }
    }

    @Test
    void defaultReaderTreatsTruncatedBodiesAsTransient() throws Exception {
        final HttpServer server = HttpServer.create(new InetSocketAddress(0), 0);
        server.createContext("/repos/" + REPO + "/tarball/" + SHA, exchange -> {
            exchange.sendResponseHeaders(200, 100);
            exchange.getResponseBody().write(new byte[10]);
            exchange.close();
        });
        server.start();
        try {
            final int port = server.getAddress().getPort();
            final GitHubContentsClientHttp client = localClient(
                    "http://localhost:" + port, LIMIT_BYTES, Duration.ofSeconds(5));

            assertThatThrownBy(() -> client.fetchTarball(ref()))
                    .isInstanceOf(TransientDownloadException.class);
        } finally {
            server.stop(0);
        }
    }

    @Test
    void defaultReaderTimesOutWhileTheBodyStalls() throws Exception {
        // The body stalls until the test releases the latch, so the client's 300 ms wall-clock
        // timeout fires deterministically without a fixed sleep keeping the handler alive.
        final CountDownLatch release = new CountDownLatch(1);
        final HttpServer server = HttpServer.create(new InetSocketAddress(0), 0);
        server.createContext("/repos/" + REPO + "/tarball/" + SHA, exchange -> {
            exchange.sendResponseHeaders(200, 1);
            try {
                release.await(10, TimeUnit.SECONDS);
            } catch (final InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            try (var output = exchange.getResponseBody()) {
                output.write((byte) 1);
            }
        });
        server.start();
        try {
            final int port = server.getAddress().getPort();
            final GitHubContentsClientHttp client = localClient(
                    "http://localhost:" + port, LIMIT_BYTES, Duration.ofMillis(300));

            assertThatThrownBy(() -> client.fetchTarball(ref()))
                    .isInstanceOf(TransientDownloadException.class);
        } finally {
            release.countDown();
            server.stop(0);
        }
    }
}