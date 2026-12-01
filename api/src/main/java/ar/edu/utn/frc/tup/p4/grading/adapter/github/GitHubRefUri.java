package ar.edu.utn.frc.tup.p4.grading.adapter.github;

import ar.edu.utn.frc.tup.p4.executions.domain.RepoRef;
import ar.edu.utn.frc.tup.p4.shared.TestsScope;
import java.net.URI;
import java.util.regex.Pattern;

/**
 * Validation and URL building for GitHub repository references: keeps traversal
 * attempts (`../`), embedded queries and fragments out of the tarball URL.
 */
final class GitHubRefUri {

    /** Allowed scheme of the GitHub API base URL. */
    private static final String SCHEME_HTTP = "http";

    /** Allowed scheme of the GitHub API base URL. */
    private static final String SCHEME_HTTPS = "https";

    /** `owner/repo` with the canonical pattern, without `.` or `..` segments. */
    private static final Pattern REPO_PATTERN =
            Pattern.compile(TestsScope.REPO_PATTERN);

    /** Single ref segment (a sha or a slash-free branch name). */
    private static final Pattern REF_PATTERN =
            Pattern.compile("[A-Za-z0-9][A-Za-z0-9_.-]*");

    /** Utility holder; never instantiated. */
    private GitHubRefUri() {
        throw new IllegalStateException("utility class");
    }

    /**
     * @param ref the requested repository and ref
     * @throws IllegalArgumentException when the ref would escape the repository
     */
    static void requirePlainRef(final RepoRef ref) {
        if (!REPO_PATTERN.matcher(ref.repo()).matches()
                || !REF_PATTERN.matcher(ref.sha()).matches()) {
            throw new IllegalArgumentException("expected owner/repo and a plain ref: " + ref);
        }
    }

    /**
     * @param targetUri the GitHub API base URL
     * @param allowInsecureHttp whether an http:// base URL is accepted
     * @return the normalized base URL, slash-terminated and http(s)
     */
    static URI baseUrl(final String targetUri, final boolean allowInsecureHttp) {
        if (targetUri == null || targetUri.isBlank()) {
            throw new IllegalArgumentException("targetUri must not be blank");
        }
        final URI uri = URI.create(withTrailingSlash(targetUri));
        final String scheme = uri.getScheme();
        if (scheme == null || (!SCHEME_HTTP.equalsIgnoreCase(scheme)
                && !SCHEME_HTTPS.equalsIgnoreCase(scheme))) {
            throw new IllegalArgumentException("targetUri must be an http(s) URL: " + targetUri);
        }
        if (SCHEME_HTTP.equalsIgnoreCase(scheme) && !allowInsecureHttp) {
            throw new IllegalArgumentException("targetUri must use https unless the insecure http "
                    + "is explicitly allowed: " + targetUri);
        }
        if (uri.getRawQuery() != null || uri.getRawFragment() != null) {
            throw new IllegalArgumentException(
                    "targetUri must not carry a query or a fragment: " + targetUri);
        }
        return uri;
    }

    /**
     * @param baseUri the slash-terminated GitHub API base URL
     * @param ref the requested repository and ref
     * @return the tarball download URL
     */
    static URI tarballOf(final URI baseUri, final RepoRef ref) {
        return baseUri.resolve("repos/" + ref.repo() + "/tarball/" + ref.sha());
    }

    private static String withTrailingSlash(final String value) {
        return value.endsWith("/") ? value : value + "/";
    }
}

