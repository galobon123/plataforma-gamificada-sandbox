package ar.edu.utn.frc.tup.p4.grading.adapter.github;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GitHubPropertiesTest {

    private static final String TOKEN = "ghs_secret-token-123";

    private static GitHubProperties props(final String token) {
        return new GitHubProperties(token, "https://api.github.com", false, 1024 * 1024, 10_000L,
                3, 1000L, 2L, 30_000L);
    }

    @Test
    void keepsTheToken() {
        assertEquals(TOKEN, props(TOKEN).token());
    }

    @Test
    void appliesDownloadSettings() {
        final GitHubProperties properties = props(TOKEN);

        assertEquals("https://api.github.com", properties.apiBaseUrl());
        assertEquals(1024 * 1024, properties.maxTarballBytes());
        assertEquals(10_000L, properties.timeoutMs());
    }

    @Test
    void keepsTheBackoffDefaults() {
        final GitHubProperties properties = props(TOKEN);

        assertEquals(3, properties.maxDownloadAttempts());
        assertEquals(1000L, properties.backoffInitialMs());
        assertEquals(2.0, properties.backoffMultiplier());
        assertEquals(30_000L, properties.backoffMaxMs());
    }

    @Test
    void allowsMissingStaticTokenForTheM2mPath() {
        assertNull(props(null).token());
        assertTrue(props("").token().isBlank());
        assertTrue(props("   ").token().isBlank());
    }

    @Test
    void rejectsBlankBaseUrl() {
        assertThrows(IllegalArgumentException.class,
                () -> new GitHubProperties(TOKEN, "   ", false, 1024, 10_000L,
                        3, 1000L, 2L, 30_000L));
    }

    @Test
    void rejectsAnInsecureHttpBaseUrl() {
        final IllegalArgumentException failure = assertThrows(IllegalArgumentException.class,
                () -> new GitHubProperties(TOKEN, "http://ghe.example.edu/api/v3", false, 1024, 10_000L,
                        3, 1000L, 2L, 30_000L));

        assertTrue(failure.getMessage().contains("app.github.api-base-url"));
    }

    @Test
    void acceptsAnInsecureHttpBaseUrlWhenTheOptInIsOn() {
        final GitHubProperties properties = new GitHubProperties(TOKEN, "http://ghe.example.edu/api/v3", true,
                1024, 10_000L, 3, 1000L, 2L, 30_000L);

        assertTrue(properties.allowInsecureHttp());
    }

    @Test
    void rejectsNonPositiveLimit() {
        assertThrows(IllegalArgumentException.class,
                () -> new GitHubProperties(TOKEN, "https://api.github.com", false, 0, 10_000L,
                        3, 1000L, 2L, 30_000L));
    }

    @Test
    void rejectsNonPositiveTimeout() {
        assertThrows(IllegalArgumentException.class,
                () -> new GitHubProperties(TOKEN, "https://api.github.com", false, 1024, 0L,
                        3, 1000L, 2L, 30_000L));
    }

    @Test
    void rejectsImpossibleAttemptCount() {
        assertThrows(IllegalArgumentException.class,
                () -> new GitHubProperties(TOKEN, "https://api.github.com", false, 1024, 10_000L,
                        0, 1000L, 2L, 30_000L));
    }

    @Test
    void rejectsNegativeInitialBackoff() {
        assertThrows(IllegalArgumentException.class,
                () -> new GitHubProperties(TOKEN, "https://api.github.com", false, 1024, 10_000L,
                        3, -1L, 2L, 30_000L));
    }

    @Test
    void rejectsInitialBackoffBeyondTheMaximum() {
        assertThrows(IllegalArgumentException.class,
                () -> new GitHubProperties(TOKEN, "https://api.github.com", false, 1024, 10_000L,
                        3, 40_000L, 2L, 30_000L));
    }

    @Test
    void rejectsAMultiplierBelowOne() {
        assertThrows(IllegalArgumentException.class,
                () -> new GitHubProperties(TOKEN, "https://api.github.com", false, 1024, 10_000L,
                        3, 1000L, 0L, 30_000L));
    }

    @Test
    void acceptsAFractionalMultiplierAboveOne() {
        final GitHubProperties properties = new GitHubProperties(TOKEN, "https://api.github.com", false,
                1024, 10_000L, 3, 1000L, 1.5, 30_000L);

        assertEquals(1.5, properties.backoffMultiplier());
    }

    @Test
    void rejectsAFractionalMultiplierBelowOne() {
        assertThrows(IllegalArgumentException.class,
                () -> new GitHubProperties(TOKEN, "https://api.github.com", false, 1024, 10_000L,
                        3, 1000L, 0.5, 30_000L));
    }

    @Test
    void rejectsANotANumberMultiplier() {
        assertThrows(IllegalArgumentException.class,
                () -> new GitHubProperties(TOKEN, "https://api.github.com", false, 1024, 10_000L,
                        3, 1000L, Double.NaN, 30_000L));
    }

    @Test
    void toStringNeverExposesTheToken() {
        final String rendered = props(TOKEN).toString();

        assertFalse(rendered.contains(TOKEN));
    }
}
