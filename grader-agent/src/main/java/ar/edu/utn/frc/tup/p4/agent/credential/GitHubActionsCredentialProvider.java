package ar.edu.utn.frc.tup.p4.agent.credential;

import ar.edu.utn.frc.tup.p4.agent.config.AgentConfigException;
import ar.edu.utn.frc.tup.p4.agent.config.Environment;
import ar.edu.utn.frc.tup.p4.agent.config.SecureEndpoint;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Function;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Requests a NEW OIDC token from GitHub Actions on every call; never caches. */
public final class GitHubActionsCredentialProvider implements CredentialProvider {

    /** Audience the grading module validates by default. */
    public static final String DEFAULT_AUDIENCE = "sandbox-grader";
    /** Variable with the token endpoint, present when the job has id-token: write. */
    public static final String REQUEST_URL_VARIABLE = "ACTIONS_ID_TOKEN_REQUEST_URL";
    /** Variable with the credential for the token endpoint. */
    public static final String REQUEST_TOKEN_VARIABLE = "ACTIONS_ID_TOKEN_REQUEST_TOKEN";
    /** Time to open the connection. */
    public static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(5);
    /** Time to get the whole response, body included. */
    public static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(10);

    /** A token response is a small JSON; a longer one is rejected. */
    private static final int MAX_BODY_BYTES = 64 * 1024;
    /** Reads the {"value": ...} response. */
    private static final JsonMapper MAPPER = JsonMapper.builder().build();

    /** Shared client; thread-safe. */
    private final HttpClient http;
    /** Token endpoint, as given by the runner environment. */
    private final URI endpoint;
    /** Credential for the token endpoint; never logged. */
    private final String credential;
    /** The {@code aud} claim of the tokens. */
    private final String aud;
    /** Deadline for the whole exchange. */
    private final Duration timeout;

    /**
     * Creates the provider.
     *
     * @param client       HTTP client to use
     * @param requestUrl   the token endpoint
     * @param requestToken the credential for the endpoint
     * @param audience     the audience to request
     */
    public GitHubActionsCredentialProvider(HttpClient client, URI requestUrl, String requestToken, String audience) {
        this(client, requestUrl, requestToken, audience, REQUEST_TIMEOUT);
    }

    private GitHubActionsCredentialProvider(HttpClient client, URI requestUrl, String requestToken, String audience,
            Duration deadline) {
        // A line break in the token would break the Authorization header.
        if (requestToken.chars().anyMatch(Character::isISOControl)) {
            throw new IllegalArgumentException("the request token has control characters");
        }
        this.http = client;
        this.endpoint = requestUrl;
        this.credential = requestToken;
        this.aud = audience;
        this.timeout = deadline;
    }

    /**
     * Builds the provider from the Actions environment.
     *
     * @param env the environment, by variable name
     * @return a provider with the default audience
     * @throws AgentConfigException if the job lacks {@code id-token: write}
     */
    public static GitHubActionsCredentialProvider fromEnvironment(Function<String, String> env)
            throws AgentConfigException {
        String url = Environment.required(env, REQUEST_URL_VARIABLE);
        String token = Environment.required(env, REQUEST_TOKEN_VARIABLE);
        HttpClient client = HttpClient.newBuilder()
                .connectTimeout(CONNECT_TIMEOUT)
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
        return new GitHubActionsCredentialProvider(client, SecureEndpoint.parse(url, REQUEST_URL_VARIABLE), token,
                DEFAULT_AUDIENCE);
    }

    /**
     * Copies the provider with another deadline for the whole exchange.
     *
     * @param deadline time to get the whole response, body included
     * @return a provider that is otherwise the same
     */
    public GitHubActionsCredentialProvider withDeadline(Duration deadline) {
        return new GitHubActionsCredentialProvider(http, endpoint, credential, aud, deadline);
    }

    @Override
    public BearerToken token() throws CredentialException {
        HttpRequest request = HttpRequest.newBuilder(withAudience())
                .timeout(timeout)
                .header("Authorization", "Bearer " + credential)
                .header("Accept", "application/json")
                .GET()
                .build();
        byte[] body = send(request);
        String value = extractValue(body).orElseThrow(
                () -> new CredentialException("OIDC token response has no usable value"));
        return new BearerToken(value);
    }

    private URI withAudience() {
        String base = endpoint.toString();
        String separator = base.indexOf('?') >= 0 ? "&" : "?";
        return URI.create(base + separator + "audience=" + URLEncoder.encode(aud, StandardCharsets.UTF_8));
    }

    private byte[] send(HttpRequest request) throws CredentialException {
        CompletableFuture<HttpResponse<byte[]>> exchange = http.sendAsync(request, info -> isSuccess(info.statusCode())
                ? new BoundedBodySubscriber(MAX_BODY_BYTES)
                : HttpResponse.BodySubscribers.replacing(null));
        HttpResponse<byte[]> response;
        try {
            // Unlike the request timeout, this also bounds the body.
            response = exchange.get(timeout.toMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            exchange.cancel(true);
            throw new CredentialException("OIDC token request timed out after " + timeout.toMillis() + " ms", e);
        } catch (ExecutionException e) {
            String kind = e.getCause() == null ? "unknown" : e.getCause().getClass().getSimpleName();
            throw new CredentialException("OIDC token request failed: " + kind, e);
        } catch (InterruptedException e) {
            exchange.cancel(true);
            Thread.currentThread().interrupt();
            throw new CredentialException("OIDC token request was interrupted", e);
        }
        if (!isSuccess(response.statusCode())) {
            throw new CredentialException("OIDC token request failed with HTTP status " + response.statusCode());
        }
        return response.body();
    }

    private static boolean isSuccess(int status) {
        return status >= HttpURLConnection.HTTP_OK && status < HttpURLConnection.HTTP_MULT_CHOICE;
    }

    private static Optional<String> extractValue(byte[] body) {
        try {
            JsonNode value = MAPPER.readTree(body).path("value");
            return value.isString() && !value.asString().isBlank() ? Optional.of(value.asString()) : Optional.empty();
        } catch (JacksonException e) {
            // The parser message may quote the body, so it is dropped on purpose.
            return Optional.empty();
        }
    }
}
