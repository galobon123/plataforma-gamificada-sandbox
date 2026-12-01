package ar.edu.utn.frc.tup.p4.grading.adapter.github;

import ar.edu.utn.frc.tup.p4.executions.domain.RepoRef;
import ar.edu.utn.frc.tup.p4.shared.TestsScope;
import java.util.regex.Pattern;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The GitHub repository reference must follow the one canonical
 * {@code owner/repo} pattern of the platform ({@link TestsScope#REPO_PATTERN}),
 * so the targets, the assignment requests and the tarball URLs agree on what a
 * repository is (issue #492).
 */
class GitHubRefUriTest {

    private static final String SHA = "a".repeat(40);

    @ParameterizedTest
    @ValueSource(strings = {"owner/repo", "owner/.github", "2026-P4-BE/tpi-grading-pipeline"})
    @DisplayName("requirePlainRef accepts the repositories the canonical pattern accepts")
    void acceptsCanonicalRepositories(final String repo) {
        assertThatCode(() -> GitHubRefUri.requirePlainRef(new RepoRef(repo, SHA)))
                .doesNotThrowAnyException();
    }

    @ParameterizedTest
    @ValueSource(strings = {"owner/..", "../repo", "owner/repo/..", "..", "owner/repo?x=1", "owner/repo#f",
            "owner/Key", "owner/ſource"})
    @DisplayName("requirePlainRef rejects traversal, queries, fragments and Unicode case-fold look-alikes")
    void rejectsTraversalQueriesAndFragments(final String repo) {
        assertThatThrownBy(() -> GitHubRefUri.requirePlainRef(new RepoRef(repo, SHA)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("requirePlainRef rejects a ref that is not a plain segment")
    void rejectsNonPlainRef() {
        assertThatThrownBy(() -> GitHubRefUri.requirePlainRef(new RepoRef("owner/repo", "refs/heads/main")))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"owner/repo", "owner/.github", "owner/..", "../repo", "owner/repo?x=1"})
    @DisplayName("requirePlainRef accepts exactly what the canonical pattern accepts")
    void agreesWithTheCanonicalPattern(final String repo) {
        final boolean canonicalAccepts = Pattern.compile(TestsScope.REPO_PATTERN).matcher(repo).matches();

        assertThat(canonicalAccepts)
                .as("canonical pattern verdict for '%s'", repo)
                .isEqualTo(accepts(repo));
    }

    @Test
    @DisplayName("baseUrl accepts an https base URL and normalizes it")
    void acceptsAnHttpsBaseUrl() {
        assertThat(GitHubRefUri.baseUrl("https://api.github.com", false).toString())
                .isEqualTo("https://api.github.com/");
    }

    @Test
    @DisplayName("baseUrl rejects an http base URL when the opt-in is off")
    void rejectsAnInsecureBaseUrlWithoutTheOptIn() {
        assertThatThrownBy(() -> GitHubRefUri.baseUrl("http://ghe.example.edu/api/v3", false))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("https");
    }

    @Test
    @DisplayName("baseUrl accepts an http base URL when the opt-in is on")
    void acceptsAnInsecureBaseUrlWithTheOptIn() {
        assertThat(GitHubRefUri.baseUrl("http://ghe.example.edu/api/v3", true).toString())
                .isEqualTo("http://ghe.example.edu/api/v3/");
    }

    @ParameterizedTest
    @ValueSource(strings = {"ftp://example.org", "file:///tmp/repo", "ghe.example.edu/api/v3"})
    @DisplayName("baseUrl rejects a base URL that is not an absolute http(s) URL")
    void rejectsAnUnsupportedBaseUrl(final String baseUrl) {
        assertThatThrownBy(() -> GitHubRefUri.baseUrl(baseUrl, false))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"https://api.github.com?page=1", "https://api.github.com#sec"})
    @DisplayName("baseUrl rejects a base URL that carries a query or a fragment")
    void rejectsABaseUrlWithQueryOrFragment(final String baseUrl) {
        assertThatThrownBy(() -> GitHubRefUri.baseUrl(baseUrl, false))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private static boolean accepts(final String repo) {
        try {
            GitHubRefUri.requirePlainRef(new RepoRef(repo, SHA));
            return true;
        } catch (final IllegalArgumentException rejected) {
            return false;
        }
    }
}
