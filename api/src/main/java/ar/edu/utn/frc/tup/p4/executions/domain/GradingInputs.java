package ar.edu.utn.frc.tup.p4.executions.domain;

import ar.edu.utn.frc.tup.p4.shared.TestsScope;
import java.util.Objects;

/**
 * What the coordinator needs to fetch for a job: the student source, the
 * private tests and the path of {@code grading.yml} inside the tests repo.
 *
 * @param source the student repository at its commit
 * @param tests the tests repository at its commit
 * @param testsPath the path of {@code grading.yml} inside the tests tarball
 */
public record GradingInputs(RepoRef source, RepoRef tests, String testsPath) {

    /**
     * Rejects null components and normalizes the tests repository to lowercase,
     * the canonical form of the challenge key (GitHub repository names are
     * case-insensitive).
     */
    public GradingInputs {
        Objects.requireNonNull(source, "source");
        Objects.requireNonNull(tests, "tests");
        Objects.requireNonNull(testsPath, "testsPath");
        tests = new RepoRef(TestsScope.normalizeRepo(tests.repo()), tests.sha());
    }
}
