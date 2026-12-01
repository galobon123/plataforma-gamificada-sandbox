package ar.edu.utn.frc.tup.p4.shared;

import java.util.Locale;

/**
 * Shared validation constants for a {@code (tests_repo, tests_path)}
 * scope (HU-10.3-T2).
 */
public final class TestsScope {

    /**
     * Allowed GitHub repository format {@code owner/repo} without {@code .}
     * or {@code ..} segments.
     */
    public static final String REPO_PATTERN =
            "^(?!\\.\\.?/)[A-Za-z0-9._-]+/(?!\\.\\.?$)[A-Za-z0-9._-]+$";

    /**
     * Allowed relative path format for {@code tests_path} without leading
     * slash, {@code ..}, or {@code .} segments.
     */
    public static final String TESTS_PATH_PATTERN =
            "^(?!.*\\.\\.)(?!(?:.*/)?\\.(?:/|$))[A-Za-z0-9._-]+(/[A-Za-z0-9._-]+)*$";

    /** Maximum length of {@code tests_repo} on the wire and in persistence. */
    public static final int REPO_MAX_LENGTH = 200;

    /** Maximum length of {@code tests_path} on the HTTP wire. */
    public static final int TESTS_PATH_MAX_LENGTH = 256;

    private TestsScope() {
    }

    /**
     * Canonical form of a tests repository. GitHub repository identifiers are
     * case-insensitive, so the scope key is stored and compared in lowercase.
     *
     * @param testsRepo tests repository as {@code owner/repo}
     * @return the repository in lowercase
     */
    public static String normalizeRepo(final String testsRepo) {
        return testsRepo.toLowerCase(Locale.ROOT);
    }
}
