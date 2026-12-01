package ar.edu.utn.frc.tup.p4.grading.adapter.github;

import ar.edu.utn.frc.tup.p4.grading.domain.port.GitHubTokenProvider;
import java.util.ArrayList;
import java.util.List;

/**
 * Fixed-token provider for tests. Records the repos of each call.
 */
public class FakeGitHubTokenProvider implements GitHubTokenProvider {

    private final String token;
    private final List<List<String>> requested = new ArrayList<>();

    /** Creates a fake that issues {@code "fake-token"}. */
    public FakeGitHubTokenProvider() {
        this("fake-token");
    }

    /**
     * Creates a fake that issues the given token.
     *
     * @param token the token to issue
     */
    public FakeGitHubTokenProvider(final String token) {
        this.token = token;
    }

    @Override
    public String tokenFor(final String... repos) {
        if (repos == null || repos.length == 0) {
            throw new IllegalArgumentException("at least one repo is required");
        }
        for (final String repo : repos) {
            if (repo == null || repo.isBlank()) {
                throw new IllegalArgumentException("repos must not contain blanks");
            }
        }
        requested.add(List.of(repos));
        return token;
    }

    /**
     * Tells how many tokens were issued.
     *
     * @return the number of issued tokens
     */
    public int tokensIssued() {
        return requested.size();
    }

    /**
     * Lists the repos of each call, in call order.
     *
     * @return the requested repos per call
     */
    public List<List<String>> requestedRepos() {
        return List.copyOf(requested);
    }
}
