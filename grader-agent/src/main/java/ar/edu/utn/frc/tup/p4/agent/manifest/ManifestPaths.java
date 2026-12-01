package ar.edu.utn.frc.tup.p4.agent.manifest;

import java.util.Objects;

/**
 * Paths of the job; the API ones go through {@link ApiPaths#url}, not resolve.
 *
 * @param source    API path of the student's source archive
 * @param tests     API path of the hidden tests archive
 * @param testsPath relative folder of the test classes inside that archive
 * @param result    API path where the result is posted
 */
public record ManifestPaths(String source, String tests, String testsPath, String result) {

    /** Rejects a missing path. */
    public ManifestPaths {
        Objects.requireNonNull(source, "source");
        Objects.requireNonNull(tests, "tests");
        Objects.requireNonNull(testsPath, "testsPath");
        Objects.requireNonNull(result, "result");
    }
}
