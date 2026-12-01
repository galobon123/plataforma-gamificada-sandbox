package ar.edu.utn.frc.tup.p4.grading.adapter.github;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** The explicit local/demo credential: a static read-only token from configuration. */
class ConfigGitHubTokenProviderTest {

    private static final String TOKEN = "ghs_secret-token-123";

    private final ConfigGitHubTokenProvider provider =
            new ConfigGitHubTokenProvider(new GitHubProperties(TOKEN,
                    "https://api.github.com", false, 1024 * 1024, 10_000L,
                    3, 1000L, 2.0, 30_000L));

    @Test
    void returnsTheConfiguredToken() {
        assertEquals(TOKEN,
                provider.tokenFor("tpi-org/alumno-123-ej4", "tpi-org/private-tests"));
    }

    @Test
    void rejectsAMissingTokenInsteadOfFallingBack() {
        assertThrows(IllegalArgumentException.class, () -> new ConfigGitHubTokenProvider(
                new GitHubProperties(null, "https://api.github.com", false,
                        1024 * 1024, 10_000L, 3, 1000L, 2.0, 30_000L)));
        assertThrows(IllegalArgumentException.class, () -> new ConfigGitHubTokenProvider(
                new GitHubProperties("  ", "https://api.github.com", false,
                        1024 * 1024, 10_000L, 3, 1000L, 2.0, 30_000L)));
    }

    @Test
    void rejectsNullRepos() {
        assertThrows(IllegalArgumentException.class, () -> provider.tokenFor((String[]) null));
    }

    @Test
    void rejectsEmptyRepos() {
        assertThrows(IllegalArgumentException.class, provider::tokenFor);
    }

    @Test
    void rejectsBlankRepo() {
        assertThrows(IllegalArgumentException.class,
                () -> provider.tokenFor("tpi-org/alumno-123-ej4", "  "));
    }

    @Test
    void validationMessagesNeverExposeTheToken() {
        final IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                provider::tokenFor);

        assertFalse(e.getMessage().contains(TOKEN));
    }
}
