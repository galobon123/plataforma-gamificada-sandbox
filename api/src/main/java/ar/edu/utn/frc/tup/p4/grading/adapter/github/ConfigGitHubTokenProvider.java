package ar.edu.utn.frc.tup.p4.grading.adapter.github;

import ar.edu.utn.frc.tup.p4.grading.domain.port.GitHubTokenProvider;

/**
 * Explicit local/demo/test {@link GitHubTokenProvider}: a static read-only
 * token from configuration. It is not a production fallback. Never logs the
 * token.
 */
public final class ConfigGitHubTokenProvider implements GitHubTokenProvider {

    /** The GitHub configuration. */
    private final GitHubProperties properties;

    /**
     * Creates the provider over the configured properties.
     *
     * @param props the GitHub configuration
     * @throws IllegalArgumentException if the static token is missing
     */
    public ConfigGitHubTokenProvider(final GitHubProperties props) {
        if (props.token() == null || props.token().isBlank()) {
            throw new IllegalArgumentException("app.github.token must not be blank");
        }
        this.properties = props;
    }

    @Override
    public String tokenFor(final String... repos) {
        requireRepos(repos);
        return properties.token();
    }

    private static void requireRepos(final String... repos) {
        if (repos == null || repos.length == 0) {
            throw new IllegalArgumentException("at least one repo is required");
        }
        for (final String repo : repos) {
            if (repo == null || repo.isBlank()) {
                throw new IllegalArgumentException("repos must not contain blanks");
            }
        }
    }
}
