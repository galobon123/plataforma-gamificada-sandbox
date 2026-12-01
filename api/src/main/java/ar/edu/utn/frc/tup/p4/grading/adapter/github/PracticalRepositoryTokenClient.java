package ar.edu.utn.frc.tup.p4.grading.adapter.github;

import ar.edu.utn.frc.tup.p4.grading.domain.port.PermanentDownloadException;
import ar.edu.utn.frc.tup.p4.grading.domain.port.TransientDownloadException;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.Objects;

/**
 * Sends one repository-scoped installation-token request to Practical and
 * validates its response. The endpoint must stay on the configured gateway
 * origin, and failures never retain messages that may quote credentials.
 */
final class PracticalRepositoryTokenClient {

    /** JSON codec. */
    private static final ObjectMapper MAPPER = new ObjectMapper();

    /** Practical installation-token endpoint. */
    private final URI installationTokenUri;

    /** Request timeout. */
    private final Duration timeout;

    /** Time source, replaceable in tests. */
    private final Clock clock;

    /** HTTP transport. */
    private final HttpClient http;

    PracticalRepositoryTokenClient(final PracticalGitHubTokenProperties tokenProperties,
            final Clock timeSource, final HttpClient httpClient) {
        this.timeout = Duration.ofMillis(tokenProperties.timeoutMs());
        this.clock = Objects.requireNonNull(timeSource, "clock");
        this.http = Objects.requireNonNull(httpClient, "http");
        this.installationTokenUri = tokenProperties.installationTokenUri();
    }

    @SuppressWarnings({"PMD.AvoidLosingExceptionInformation", "PMD.PreserveStackTrace"})
    HttpResponse<String> post(final String repo, final String serviceToken) {
        final HttpRequest request;
        try {
            request = HttpRequest.newBuilder()
                    .uri(installationTokenUri)
                    .timeout(timeout)
                    .header("Authorization", "Bearer " + serviceToken)
                    .header("Content-Type", "application/json")
                    .header("Accept", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(bodyOf(repo)))
                    .build();
        } catch (final JsonProcessingException ex) {
            throw new PermanentDownloadException("The installation token request cannot be serialized");
        } catch (final IllegalArgumentException ex) {
            // The JDK message may quote a header value, so the cause is dropped on purpose.
            throw new PermanentDownloadException("The installation token request is invalid");
        }
        try {
            return http.send(request, HttpResponse.BodyHandlers.ofString());
        } catch (final IOException ex) {
            throw new TransientDownloadException("Practical cannot be reached now", ex);
        } catch (final InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new TransientDownloadException("Interrupted while requesting an installation token", ex);
        }
    }

    private static String bodyOf(final String repo) throws JsonProcessingException {
        return MAPPER.writeValueAsString(new RepositoryRequest(repo));
    }

    @SuppressWarnings({"PMD.AvoidLosingExceptionInformation", "PMD.PreserveStackTrace"})
    String parse(final String repo, final String body) {
        final TokenResponse response;
        try {
            response = MAPPER.readValue(body, TokenResponse.class);
        } catch (final JsonProcessingException ex) {
            // The Jackson message may quote the response body, which carries the token.
            throw new PermanentDownloadException(
                    "Practical returned an unreadable installation token for " + repo);
        }
        if (response == null || response.token() == null || response.token().isBlank()) {
            throw new PermanentDownloadException(
                    "Practical returned no installation token for " + repo);
        }
        if (response.expiresAt() == null || response.expiresAt().isBlank()) {
            throw new PermanentDownloadException(
                    "Practical returned no installation token expiry for " + repo);
        }
        final Instant expiresAt;
        try {
            expiresAt = Instant.parse(response.expiresAt());
        } catch (final DateTimeParseException ex) {
            // The parse message may quote the response body, which carries the token/expiry.
            throw new PermanentDownloadException(
                    "Practical returned an invalid installation token expiry for " + repo);
        }
        if (!expiresAt.isAfter(clock.instant())) {
            throw new TransientDownloadException(
                    "Practical returned an expired installation token for " + repo);
        }
        return response.token();
    }

    private record RepositoryRequest(@JsonProperty("repository") String repository) {
    }

    private record TokenResponse(@JsonProperty("token") String token,
            @JsonProperty("expires_at") String expiresAt) {
    }
}
