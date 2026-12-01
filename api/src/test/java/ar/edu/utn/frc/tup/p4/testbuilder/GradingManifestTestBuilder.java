package ar.edu.utn.frc.tup.p4.testbuilder;

import ar.edu.utn.frc.tup.p4.grading.domain.manifest.GradingManifest;
import ar.edu.utn.frc.tup.p4.grading.domain.manifest.ManifestLimits;
import ar.edu.utn.frc.tup.p4.grading.domain.manifest.ManifestMaterial;
import ar.edu.utn.frc.tup.p4.grading.domain.manifest.ManifestSuite;
import ar.edu.utn.frc.tup.p4.grading.domain.manifest.RunnerSpec;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

/**
 * Fluent builder for creating {@link GradingManifest} protocol-B test instances.
 */
public final class GradingManifestTestBuilder {

    /** Default runner image pinned by SHA-256 digest. */
    private static final String DEFAULT_IMAGE =
            "ghcr.io/2026-p4-be/runner@sha256:0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";

    /** Default decimal job id string. */
    private static final String DEFAULT_JOB_ID = "42";

    /** Default CPU allocation. */
    private static final BigDecimal DEFAULT_CPUS = new BigDecimal("2.0");

    /** Default memory in MB. */
    private static final int DEFAULT_MEMORY_MB = 1024;

    /** Default max process limit. */
    private static final int DEFAULT_PIDS = 256;

    /** Default timeout in seconds. */
    private static final int DEFAULT_TIMEOUT_SEC = 180;

    /** Default max result payload bytes. */
    private static final int DEFAULT_MAX_RESULT_BYTES = 262_144;

    /** Default max tarball bytes. */
    private static final long DEFAULT_MAX_TARBALL_BYTES = 10_485_760L;

    /** Default suite id. */
    private static final String DEFAULT_SUITE_ID = "suite-1";

    /** Default test class name. */
    private static final String DEFAULT_CLASS = "ar.edu.utn.frc.tup.p4.ExerciseTest";

    private String jobId = DEFAULT_JOB_ID;
    private String image = DEFAULT_IMAGE;
    private BigDecimal cpus = DEFAULT_CPUS;
    private int memoryMb = DEFAULT_MEMORY_MB;
    private int pids = DEFAULT_PIDS;
    private int timeoutSec = DEFAULT_TIMEOUT_SEC;
    private int maxResultBytes = DEFAULT_MAX_RESULT_BYTES;
    private long maxTarballBytes = DEFAULT_MAX_TARBALL_BYTES;
    private String testsPath = "exercises/tp1";
    private final List<ManifestSuite> suites = new ArrayList<>();

    private GradingManifestTestBuilder() {
        suites.add(new ManifestSuite(DEFAULT_SUITE_ID, List.of(DEFAULT_CLASS), null, 60));
    }

    /**
     * Entrypoint for builder with valid protocol-B defaults.
     * @return a new builder
     */
    public static GradingManifestTestBuilder aGradingManifest() {
        return new GradingManifestTestBuilder();
    }

    /**
     * Overrides decimal job id string.
     * @param id decimal job id
     * @return this builder
     */
    public GradingManifestTestBuilder withJobId(final String id) {
        this.jobId = id;
        return this;
    }

    /**
     * Overrides runner image digest.
     * @param runnerImage pinned image
     * @return this builder
     */
    public GradingManifestTestBuilder withImage(final String runnerImage) {
        this.image = runnerImage;
        return this;
    }

    /**
     * Overrides CPU quota.
     * @param cpusQuota CPUs number
     * @return this builder
     */
    public GradingManifestTestBuilder withCpus(final BigDecimal cpusQuota) {
        this.cpus = cpusQuota;
        return this;
    }

    /**
     * Overrides memory limit in MB.
     * @param mb memory limit
     * @return this builder
     */
    public GradingManifestTestBuilder withMemoryMb(final int mb) {
        this.memoryMb = mb;
        return this;
    }

    /**
     * Overrides relative tests path inside tarball.
     * @param path relative path
     * @return this builder
     */
    public GradingManifestTestBuilder withTestsPath(final String path) {
        this.testsPath = path;
        return this;
    }

    /**
     * Adds an execution suite to the manifest.
     * @param suite manifest suite
     * @return this builder
     */
    public GradingManifestTestBuilder withSuite(final ManifestSuite suite) {
        this.suites.add(suite);
        return this;
    }

    /**
     * Clears and replaces all suites in the manifest.
     * @param newSuites manifest suites list
     * @return this builder
     */
    public GradingManifestTestBuilder withSuites(final List<ManifestSuite> newSuites) {
        this.suites.clear();
        this.suites.addAll(newSuites);
        return this;
    }

    /**
     * Constructs the validated {@link GradingManifest} instance.
     * @return configured grading manifest
     */
    public GradingManifest build() {
        final ManifestLimits limits = new ManifestLimits(cpus, memoryMb, pids, timeoutSec, maxResultBytes, maxTarballBytes);
        final RunnerSpec runner = new RunnerSpec(image, limits);
        final String sourceRoute = "/grading-jobs/" + jobId + "/source.tar";
        final String testsRoute = "/grading-jobs/" + jobId + "/tests.tar";
        final String resultRoute = "/grading-jobs/" + jobId + "/result";
        final ManifestMaterial material = new ManifestMaterial(sourceRoute, testsRoute, testsPath);
        return new GradingManifest(jobId, runner, material, List.copyOf(suites), resultRoute);
    }
}
