package ar.edu.utn.frc.tup.p4.executions.domain;

import ar.edu.utn.frc.tup.p4.shared.TestsScope;
import java.util.Objects;

/**
 * Canonical challenge identifier (HU-9.4-T1) given by private tests repo
 * and path. Repository names are normalized to lowercase because GitHub
 * repository identifiers are case-insensitive.
 *
 * @param testsRepo private tests repository as owner/name (normalized)
 * @param testsPath relative path of tests/grading.yml in the tests repo
 */
public record ChallengeRef(String testsRepo, String testsPath) {

    /**
     * Canonical separator for challenge key generation.
     */
    private static final String SEPARATOR = ":";

    /**
     * Compact constructor validating non-null/non-blank fields and normalizing
     * {@code testsRepo} to lowercase.
     */
    public ChallengeRef {
        Objects.requireNonNull(testsRepo, "testsRepo");
        Objects.requireNonNull(testsPath, "testsPath");
        if (testsRepo.isBlank()) {
            throw new IllegalArgumentException("testsRepo must not be blank");
        }
        if (testsPath.isBlank()) {
            throw new IllegalArgumentException("testsPath must not be blank");
        }
        testsRepo = TestsScope.normalizeRepo(testsRepo);
    }

    /**
     * Creates a challenge reference from {@link GradingInputs}.
     *
     * @param inputs the inputs of a dry-run draft
     * @return the challenge reference
     */
    public static ChallengeRef from(final GradingInputs inputs) {
        Objects.requireNonNull(inputs, "inputs");
        return new ChallengeRef(inputs.tests().repo(), inputs.testsPath());
    }

    /**
     * Formats canonical key for advisory locking and storage indexing.
     *
     * @return canonical key
     */
    public String canonicalKey() {
        return testsRepo + SEPARATOR + testsPath;
    }
}
