package ar.edu.utn.frc.tup.p4.testbuilder;

import ar.edu.utn.frc.tup.p4.executions.domain.GradingInputs;
import ar.edu.utn.frc.tup.p4.executions.domain.RepoRef;

/**
 * Fluent builder for creating {@link GradingInputs} test fixtures.
 */
public final class GradingInputsTestBuilder {

    /** Default student source repository. */
    private static final String DEFAULT_SOURCE_REPO = "student/exercise-repo";

    /** Default student commit SHA. */
    private static final String DEFAULT_SOURCE_SHA = "a1b2c3d4e5f6a1b2c3d4e5f6a1b2c3d4e5f6a1b2";

    /** Default private tests repository. */
    private static final String DEFAULT_TESTS_REPO = "faculty/exercise-tests";

    /** Default tests commit SHA. */
    private static final String DEFAULT_TESTS_SHA = "f6e5d4c3b2a1f6e5d4c3b2a1f6e5d4c3b2a1f6e5";

    /** Default path inside the private tests repo. */
    private static final String DEFAULT_TESTS_PATH = "exercises/tp1";

    private String sourceRepo = DEFAULT_SOURCE_REPO;
    private String sourceSha = DEFAULT_SOURCE_SHA;
    private String testsRepo = DEFAULT_TESTS_REPO;
    private String testsSha = DEFAULT_TESTS_SHA;
    private String testsPath = DEFAULT_TESTS_PATH;

    /**
     * Private constructor; use factory method.
     */
    private GradingInputsTestBuilder() {
    }

    /**
     * Entrypoint for the builder.
     * @return a new builder initialized with defaults
     */
    public static GradingInputsTestBuilder aGradingInputs() {
        return new GradingInputsTestBuilder();
    }

    /**
     * Overrides the student repository name.
     * @param repo repository owner/name
     * @return this builder
     */
    public GradingInputsTestBuilder withSourceRepo(final String repo) {
        this.sourceRepo = repo;
        return this;
    }

    /**
     * Overrides the student commit SHA.
     * @param sha commit SHA hex
     * @return this builder
     */
    public GradingInputsTestBuilder withSourceSha(final String sha) {
        this.sourceSha = sha;
        return this;
    }

    /**
     * Overrides the tests repository name.
     * @param repo tests repository owner/name
     * @return this builder
     */
    public GradingInputsTestBuilder withTestsRepo(final String repo) {
        this.testsRepo = repo;
        return this;
    }

    /**
     * Overrides the tests commit SHA.
     * @param sha commit SHA hex
     * @return this builder
     */
    public GradingInputsTestBuilder withTestsSha(final String sha) {
        this.testsSha = sha;
        return this;
    }

    /**
     * Overrides the relative path to grading.yml in tests repository.
     * @param path relative path
     * @return this builder
     */
    public GradingInputsTestBuilder withTestsPath(final String path) {
        this.testsPath = path;
        return this;
    }

    /**
     * Builds the immutable {@link GradingInputs} instance.
     * @return configured grading inputs
     */
    public GradingInputs build() {
        final RepoRef source = new RepoRef(sourceRepo, sourceSha);
        final RepoRef tests = new RepoRef(testsRepo, testsSha);
        return new GradingInputs(source, tests, testsPath);
    }
}
