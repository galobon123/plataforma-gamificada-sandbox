package ar.edu.utn.frc.tup.p4.testbuilder;

import ar.edu.utn.frc.tup.p4.grading.domain.manifest.ManifestMaterial;

/**
 * Fluent builder for creating {@link ManifestMaterial} tarball path fixtures.
 */
public final class ManifestMaterialTestBuilder {

    /** Default source tarball relative path. */
    private static final String DEFAULT_SOURCE = "/grading-jobs/42/source.tar";

    /** Default tests tarball relative path. */
    private static final String DEFAULT_TESTS = "/grading-jobs/42/tests.tar";

    /** Default tests subtree path. */
    private static final String DEFAULT_TESTS_PATH = "exercises/tp1";

    private String source = DEFAULT_SOURCE;
    private String tests = DEFAULT_TESTS;
    private String testsPath = DEFAULT_TESTS_PATH;

    private ManifestMaterialTestBuilder() {
    }

    /**
     * Entrypoint for builder with default paths.
     * @return a new builder
     */
    public static ManifestMaterialTestBuilder aManifestMaterial() {
        return new ManifestMaterialTestBuilder();
    }

    /**
     * Points both tarball routes at the given job, matching {@code GradingManifest#jobId}.
     * @param jobId decimal grading job id
     * @return this builder
     */
    public ManifestMaterialTestBuilder forJob(final String jobId) {
        this.source = "/grading-jobs/" + jobId + "/source.tar";
        this.tests = "/grading-jobs/" + jobId + "/tests.tar";
        return this;
    }

    /**
     * Overrides source tarball route.
     * @param sourcePath relative path
     * @return this builder
     */
    public ManifestMaterialTestBuilder withSource(final String sourcePath) {
        this.source = sourcePath;
        return this;
    }

    /**
     * Overrides tests tarball route.
     * @param testsPath relative path
     * @return this builder
     */
    public ManifestMaterialTestBuilder withTests(final String testsPath) {
        this.tests = testsPath;
        return this;
    }

    /**
     * Overrides tests subtree path inside tarball.
     * @param subtree relative subtree path
     * @return this builder
     */
    public ManifestMaterialTestBuilder withTestsPath(final String subtree) {
        this.testsPath = subtree;
        return this;
    }

    /**
     * Builds the validated {@link ManifestMaterial}.
     * @return configured manifest material
     */
    public ManifestMaterial build() {
        return new ManifestMaterial(source, tests, testsPath);
    }
}
