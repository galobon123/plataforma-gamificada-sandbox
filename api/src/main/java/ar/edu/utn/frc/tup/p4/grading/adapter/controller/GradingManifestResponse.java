package ar.edu.utn.frc.tup.p4.grading.adapter.controller;

import ar.edu.utn.frc.tup.p4.grading.domain.manifest.GradingManifest;
import ar.edu.utn.frc.tup.p4.grading.domain.manifest.ManifestComponentSpec;
import ar.edu.utn.frc.tup.p4.grading.domain.manifest.ManifestLimits;
import ar.edu.utn.frc.tup.p4.grading.domain.manifest.ManifestMaterial;
import ar.edu.utn.frc.tup.p4.grading.domain.manifest.ManifestSuite;
import ar.edu.utn.frc.tup.p4.grading.domain.manifest.RunnerKind;
import ar.edu.utn.frc.tup.p4.grading.domain.manifest.RunnerSpec;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.math.BigDecimal;
import java.util.List;

/**
 * Wire form of the protocol-B manifest {@code schema_version: 1} (HU-3.1-T3, spec §3): snake_case keys,
 * one {@code @JsonProperty} per multi-word component (D29). Every key is always present except
 * {@code suites[].methods}. Served by the route of HU-3.1-T2; the canonical example is
 * {@code odd/manifests/manifest-v1.example.json}.
 *
 * @param schemaVersion always 1
 * @param jobId decimal job id
 * @param runner image and limits; omitted for v3 manifests
 * @param material tarball paths and tests subtree
 * @param overlay always TESTS_OVERRIDE_SOURCE
 * @param suites runner-shaped suites
 * @param result relative path of the result endpoint
 * @param components declared components; the key is absent for a v1 manifest
 * @param selectedComponents graded component ids; the key is absent for a v1 manifest
 */
public record GradingManifestResponse(
        @JsonProperty("schema_version") int schemaVersion,
        @JsonProperty("job_id") String jobId,
        @JsonInclude(JsonInclude.Include.NON_NULL) RunnerResponse runner,
        MaterialResponse material,
        String overlay,
        List<SuiteResponse> suites,
        String result,
        @JsonInclude(JsonInclude.Include.NON_NULL) List<ComponentResponse> components,
        @JsonInclude(JsonInclude.Include.NON_NULL) @JsonProperty("selected_components")
        List<String> selectedComponents) {

    /**
     * The v1 wire form: no composition keys.
     *
     * @param version the schema version
     * @param job decimal job id
     * @param runnerSpec image and limits
     * @param materialSpec tarball paths and tests subtree
     * @param overlayMode always TESTS_OVERRIDE_SOURCE
     * @param suiteList runner-shaped suites
     * @param resultPath relative path of the result endpoint
     */
    public GradingManifestResponse(final int version, final String job, final RunnerResponse runnerSpec,
                                   final MaterialResponse materialSpec, final String overlayMode,
                                   final List<SuiteResponse> suiteList, final String resultPath) {
        this(version, job, runnerSpec, materialSpec, overlayMode, suiteList, resultPath, null, null);
    }

    /**
     * @param manifest the domain manifest
     * @return its wire form
     */
    public static GradingManifestResponse from(final GradingManifest manifest) {
        final ManifestMaterial material = manifest.material();
        final MaterialResponse materialResponse =
                new MaterialResponse(material.source(), material.tests(), material.testsPath());
        final List<SuiteResponse> suites = manifest.suites().stream().map(SuiteResponse::from).toList();
        if (manifest.components() != null) {
            return new GradingManifestResponse(manifest.schemaVersion(), manifest.jobId(), null, materialResponse,
                    manifest.overlay(), suites, manifest.result(),
                    manifest.components().stream().map(ComponentResponse::fromComponent).toList(),
                    manifest.components().stream().filter(spec -> spec.runner() != null)
                            .map(ManifestComponentSpec::componentId).toList());
        }
        final ManifestLimits limits = manifest.runner().limits();
        return new GradingManifestResponse(manifest.schemaVersion(), manifest.jobId(),
                new RunnerResponse(manifest.runner().image(), new LimitsResponse(limits.cpus(), limits.memoryMb(),
                        limits.pids(), limits.timeoutSec(), limits.maxResultBytes(), limits.maxTarballBytes()),
                        kindOf(manifest.runner())),
                materialResponse, manifest.overlay(), suites, manifest.result(),
                manifest.composition() == null ? null
                        : manifest.composition().components().stream()
                                .map(id -> new ComponentResponse(id, manifest.composition().sourceRootOf(id)))
                                .toList(),
                manifest.composition() == null ? null : manifest.composition().selectedComponents());
    }

    /**
     * @param componentId declared component id
     * @param sourceRoot folder of a selected component inside the student's repository; the key is absent for a
     *                   support component and when the job grades the repository root
     * @param testsRoot relative path of the component tests
     * @param dependsOn component ids this one depends on
     * @param runner runner image and limits
     */
    public record ComponentResponse(@JsonProperty("component_id") String componentId,
                                    @JsonInclude(JsonInclude.Include.NON_NULL) @JsonProperty("source_root") String sourceRoot,
                                    @JsonInclude(JsonInclude.Include.NON_NULL) @JsonProperty("tests_root") String testsRoot,
                                    @JsonInclude(JsonInclude.Include.NON_NULL) @JsonProperty("depends_on") List<String> dependsOn,
                                    @JsonInclude(JsonInclude.Include.NON_NULL) RunnerResponse runner) {

        /**
         * A v2 component with an optional source root.
         *
         * @param id declared component id
         * @param componentSourceRoot folder of the component inside the student repository, or null
         */
        public ComponentResponse(final String id, final String componentSourceRoot) {
            this(id, componentSourceRoot, null, null, null);
        }

        /**
         * A component without a source root.
         *
         * @param id declared component id
         */
        public ComponentResponse(final String id) {
            this(id, null, null, null, null);
        }

        static ComponentResponse fromComponent(final ManifestComponentSpec spec) {
            if (spec.runner() == null) {
                return new ComponentResponse(spec.componentId(), spec.sourceRoot(), spec.testsRoot(), spec.dependsOn(),
                        null);
            }
            final ManifestLimits limits = spec.runner().limits();
            return new ComponentResponse(spec.componentId(), spec.sourceRoot(), spec.testsRoot(), spec.dependsOn(),
                    new RunnerResponse(spec.runner().image(),
                            new LimitsResponse(limits.cpus(), limits.memoryMb(), limits.pids(), limits.timeoutSec(),
                                    limits.maxResultBytes(), limits.maxTarballBytes()),
                            kindOf(spec.runner())));
        }
    }

    // The Java runner is the default and is not written, so its manifests stay as they were.
    private static String kindOf(final RunnerSpec runner) {
        final RunnerKind kind = runner.kind();
        return kind == RunnerKind.JUNIT ? null : kind.wire();
    }

    /**
     * @param image runner image pinned by digest
     * @param limits the six limits
     * @param kind how the agent executes the image; the key is absent for the Java runner
     */
    public record RunnerResponse(String image, LimitsResponse limits,
                                 @JsonInclude(JsonInclude.Include.NON_NULL) String kind) {

        /**
         * @param runnerImage runner image pinned by digest
         * @param runnerLimits the six limits
         */
        public RunnerResponse(final String runnerImage, final LimitsResponse runnerLimits) {
            this(runnerImage, runnerLimits, null);
        }
    }

    /**
     * @param cpus CPUs of the runner
     * @param memoryMb memory in MB
     * @param pids process limit
     * @param timeoutSec total timeout in seconds
     * @param maxResultBytes largest result POST body
     * @param maxTarballBytes largest accepted tarball size in bytes
     */
    public record LimitsResponse(
            BigDecimal cpus,
            @JsonProperty("memory_mb") int memoryMb,
            int pids,
            @JsonProperty("timeout_sec") int timeoutSec,
            @JsonProperty("max_result_bytes") int maxResultBytes,
            @JsonProperty("max_tarball_bytes") long maxTarballBytes) {
    }

    /**
     * @param source relative path of the source tarball
     * @param tests relative path of the tests tarball
     * @param testsPath subtree of the tests tarball the agent keeps
     */
    public record MaterialResponse(
            String source,
            String tests,
            @JsonProperty("tests_path") String testsPath) {
    }

    /**
     * @param id suite id
     * @param classes test classes
     * @param methods test methods; the key is absent when null
     * @param timeoutSeconds per-suite timeout
     * @param componentId owning component; the key is absent in a v1 manifest
     */
    public record SuiteResponse(
            String id,
            List<String> classes,
            @JsonInclude(JsonInclude.Include.NON_ABSENT) List<String> methods,
            @JsonProperty("timeout_seconds") int timeoutSeconds,
            @JsonInclude(JsonInclude.Include.NON_NULL) @JsonProperty("component_id") String componentId) {

        /**
         * A v1 suite: no component.
         *
         * @param suiteId suite id
         * @param suiteClasses test classes
         * @param suiteMethods test methods, null when absent
         * @param suiteTimeout per-suite timeout
         */
        public SuiteResponse(final String suiteId, final List<String> suiteClasses,
                             final List<String> suiteMethods, final int suiteTimeout) {
            this(suiteId, suiteClasses, suiteMethods, suiteTimeout, null);
        }

        static SuiteResponse from(final ManifestSuite suite) {
            return new SuiteResponse(suite.id(), suite.classes(), suite.methods(), suite.timeoutSeconds(),
                    suite.componentId());
        }
    }
}
