package ar.edu.utn.frc.tup.p4.grading.domain.manifest;

import java.util.Objects;

/**
 * Where the agent downloads the two tarballs and which subtree of the tests it keeps (spec §3, M4).
 *
 * @param source relative path of the source tarball
 * @param tests relative path of the tests tarball
 * @param testsPath subtree of the tests tarball, without leading or trailing {@code /}
 */
public record ManifestMaterial(String source, String tests, String testsPath) {

    /** Cap of the agent and the runner on a path inside the tests tarball (issue #240). */
    public static final int TESTS_PATH_MAX_LENGTH = 256;

    /**
     * Requires the paths and validates {@code tests_path} with the agent's rules.
     */
    public ManifestMaterial {
        Objects.requireNonNull(source, "material.source");
        Objects.requireNonNull(tests, "material.tests");
        if (!isSafeTestsPath(testsPath)) {
            throw new IllegalArgumentException("material.tests_path must be a relative path of at most "
                    + TESTS_PATH_MAX_LENGTH + " characters, without empty, '.' or '..' segments, '\\' or control "
                    + "characters, got " + testsPath);
        }
    }

    // Mirrors the agent's check of material.tests_path, so a job stored before
    // the ingest rule was tightened fails here and not in the CI run (#240).
    private static boolean isSafeTestsPath(final String path) {
        if (path == null || path.isBlank() || path.length() > TESTS_PATH_MAX_LENGTH) {
            return false;
        }
        if (path.chars().anyMatch(c -> c == '\\' || Character.isISOControl(c))) {
            return false;
        }
        for (final String segment : path.split("/", -1)) {
            if (segment.isEmpty() || ".".equals(segment) || "..".equals(segment)) {
                return false;
            }
        }
        return true;
    }
}
