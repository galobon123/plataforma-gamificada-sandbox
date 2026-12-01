package ar.edu.utn.frc.tup.p4.grading.usecase;

import ar.edu.utn.frc.tup.p4.grading.domain.composition.ComponentRuntime;
import ar.edu.utn.frc.tup.p4.grading.domain.composition.CompositionPlan;
import ar.edu.utn.frc.tup.p4.grading.domain.composition.CompositionPlanSource;
import ar.edu.utn.frc.tup.p4.grading.domain.composition.InvalidCompositionPlanException;
import ar.edu.utn.frc.tup.p4.grading.domain.config.GradingConfig;
import ar.edu.utn.frc.tup.p4.grading.domain.config.GradingConfigParser;
import ar.edu.utn.frc.tup.p4.grading.domain.config.GradingLimits;
import ar.edu.utn.frc.tup.p4.grading.domain.config.GradingParseException;
import ar.edu.utn.frc.tup.p4.grading.domain.config.GradingSelect;
import ar.edu.utn.frc.tup.p4.grading.domain.manifest.GradingJobNotFoundException;
import ar.edu.utn.frc.tup.p4.grading.domain.manifest.GradingManifest;
import ar.edu.utn.frc.tup.p4.grading.domain.manifest.ManifestComponentSpec;
import ar.edu.utn.frc.tup.p4.grading.domain.manifest.ManifestComposition;
import ar.edu.utn.frc.tup.p4.grading.domain.manifest.ManifestInputs;
import ar.edu.utn.frc.tup.p4.grading.domain.manifest.ManifestLimits;
import ar.edu.utn.frc.tup.p4.grading.domain.manifest.ManifestMaterial;
import ar.edu.utn.frc.tup.p4.grading.domain.manifest.ManifestProfile;
import ar.edu.utn.frc.tup.p4.grading.domain.manifest.ManifestSuite;
import ar.edu.utn.frc.tup.p4.grading.domain.manifest.ManifestUnavailableException;
import ar.edu.utn.frc.tup.p4.grading.domain.manifest.RunnerKind;
import ar.edu.utn.frc.tup.p4.grading.domain.manifest.RunnerSpec;
import ar.edu.utn.frc.tup.p4.grading.domain.port.GradingManifestSource;
import ar.edu.utn.frc.tup.p4.grading.domain.port.GradingProfileCatalog;
import ar.edu.utn.frc.tup.p4.grading.domain.port.ManifestWireSize;
import ar.edu.utn.frc.tup.p4.grading.domain.profile.GradingProfile;
import ar.edu.utn.frc.tup.p4.grading.domain.profile.TestRuntime;
import ar.edu.utn.frc.tup.p4.grading.domain.profile.ToolSnapshot;
import ar.edu.utn.frc.tup.p4.grading.domain.profile.ToolSnapshotUnreadableException;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.yaml.snakeyaml.Yaml;

/**
 * Builds the protocol-B manifest of one grading job (HU-3.1-T3, spec §3 to §6). It does not look at
 * the job state: the serving rules by state are HU-3.1-T4.
 *
 * <p>{@code grading_config} holds the grading.yml as JSON (written by {@link PendingJobStep}); it is
 * turned back into YAML and re-parsed structurally without re-validating against live catalog limits.</p>
 */
public final class BuildGradingManifest {

    /** Class logger. */
    private static final Logger LOG = LoggerFactory.getLogger(BuildGradingManifest.class);

    /** Reads the stored {@code grading_config} JSON. */
    private static final ObjectMapper JSON = new ObjectMapper();

    /** Prefix of every error message. */
    private static final String JOB = "job ";

    /** What follows the job in the message of a composition that cannot be graded. */
    private static final String INVALID_COMPOSITION = ": invalid composition: ";

    /** Reads the job. */
    private final GradingManifestSource source;

    /** Parses and validates the stored grading.yml. */
    private final GradingConfigParser parser;

    /** Reads the profile configuration from the catalog. */
    private final GradingProfileCatalog catalog;

    /** Rejects a manifest whose serialized form exceeds the wire caps. */
    private final ManifestWireSize wireSize;

    /** Global {@code max_result_bytes}. */
    private final int maxResultBytes;

    /** Global {@code max_tarball_bytes}. */
    private final long maxTarballBytes;

    /** Finds the composition plan of a job, empty for a v1 job. */
    private final CompositionPlanSource plans;

    /** Whether per-component grading is enabled (#725 PR-5c). */
    private final boolean perComponentEnabled;

    /** Maximum graded components allowed per job (#725 PR-5c). */
    private final int maxGradedComponents;

    /**
     * Builder of a deployment where no job is a composition.
     *
     * @param manifestSource reads the job
     * @param configParser parses the stored grading.yml
     * @param profileCatalog reads the profile configuration from the catalog
     * @param manifestWireSize rejects a manifest over the wire caps
     * @param resultBytes global {@code max_result_bytes}
     * @param tarballBytes global {@code max_tarball_bytes}
     */
    public BuildGradingManifest(final GradingManifestSource manifestSource, final GradingConfigParser configParser,
                                final GradingProfileCatalog profileCatalog,
                                final ManifestWireSize manifestWireSize, final int resultBytes,
                                final long tarballBytes) {
        this(manifestSource, configParser, profileCatalog, manifestWireSize, resultBytes, tarballBytes,
                jobId -> Optional.empty());
    }

    /**
     * @param manifestSource reads the job
     * @param configParser parses the stored grading.yml
     * @param profileCatalog reads the profile configuration from the catalog
     * @param manifestWireSize rejects a manifest over the wire caps
     * @param resultBytes global {@code max_result_bytes}
     * @param tarballBytes global {@code max_tarball_bytes}
     * @param planSource finds the composition plan of a job; a job with one gets a manifest {@code schema_version: 2}
     */
    public BuildGradingManifest(final GradingManifestSource manifestSource, final GradingConfigParser configParser,
                                final GradingProfileCatalog profileCatalog,
                                final ManifestWireSize manifestWireSize, final int resultBytes,
                                final long tarballBytes, final CompositionPlanSource planSource) {
        this.plans = Objects.requireNonNull(planSource, "planSource");
        this.source = Objects.requireNonNull(manifestSource, "manifestSource");
        this.parser = Objects.requireNonNull(configParser, "configParser");
        this.catalog = Objects.requireNonNull(profileCatalog, "profileCatalog");
        this.wireSize = Objects.requireNonNull(manifestWireSize, "manifestWireSize");
        this.maxResultBytes = resultBytes;
        ManifestLimits.requireAtLeastOne(tarballBytes, "maxTarballBytes");
        this.maxTarballBytes = tarballBytes;
        this.perComponentEnabled = false;
        this.maxGradedComponents = 0;
    }

    private BuildGradingManifest(final BuildGradingManifest base, final boolean perComponentGraded,
                                 final int maxComponents) {
        this.source = base.source;
        this.parser = base.parser;
        this.catalog = base.catalog;
        this.wireSize = base.wireSize;
        this.maxResultBytes = base.maxResultBytes;
        this.maxTarballBytes = base.maxTarballBytes;
        this.plans = base.plans;
        this.perComponentEnabled = perComponentGraded;
        this.maxGradedComponents = maxComponents;
    }

    /**
     * The same use case for a deployment that grades per-component compositions (#725); starts with it off.
     *
     * @param perComponentGraded whether per-component compositions build a schema_version 3 manifest
     * @param maxComponents maximum graded components allowed
     * @return a use case that builds schema_version 3 manifests when enabled
     */
    public BuildGradingManifest withPerComponentGrading(final boolean perComponentGraded, final int maxComponents) {
        return new BuildGradingManifest(this, perComponentGraded, maxComponents);
    }

    /**
     * @param jobId {@code grading_job.job_id}
     * @return the manifest of that job
     * @throws GradingJobNotFoundException when no job has that id
     * @throws ManifestUnavailableException when the job exists but cannot be graded
     */
    public GradingManifest build(final long jobId) {
        final ManifestInputs inputs = findInputs(jobId);
        // One source per value: the image is always runner_image (filled at accept for a snapshotted job); the
        // limits come from the snapshot. A snapshotted job never reads the live catalog: accept already admitted
        // it and froze what it needs. A legacy row without runner_image takes the live catalog once, at its first
        // claim, and freezes image and snapshot together. A legacy row claimed before that (runner_image set,
        // no snapshot) keeps reading the live limits: no backfill.
        final Tool tool = resolveTool(inputs);
        final GradingConfig config = readConfig(inputs);
        final ManifestProfile profile = tool.pendingFreeze() == null ? tool.profile() : freezeAtFirstClaim(tool);
        final String image = profile.image();
        if (config.getImage() != null) {
            LOG.warn("grading.yml 'image' is deprecated and ignored: job {} declared '{}', profile '{}' image '{}' used",
                    jobId, sanitize(config.getImage()), inputs.profileId(), image);
        }
        final GradingLimits yml = config.getLimits();
        final int timeoutSec = ComponentRunBudget.jobTimeoutSec(yml, profile.defaultTimeoutSec());
        final int memoryMb = yml != null && yml.memoryMb() != null ? yml.memoryMb() : profile.defaultMemoryMb();
        final String id = Long.toString(jobId);
        final String base = GradingManifest.pathPrefix(id);
        final CompositionPlan plan = planOf(jobId);
        if (plan != null && perComponentEnabled) {
            final List<String> missingSourceRoot = plan.selectedComponentIds().stream()
                    .filter(componentId -> plan.declaredSourceRootOf(componentId).isEmpty())
                    .toList();
            if (missingSourceRoot.isEmpty()) {
                return buildComponentManifest(id, base, inputs, plan, config, yml, timeoutSec, memoryMb, profile);
            }
            LOG.info("Job {} retained schema_version 2: selected component(s) {} did not declare source_root",
                    jobId, missingSourceRoot);
        }
        final RunnerKind kind = runnerKindOf(inputs, plan, profile.kind());
        final ManifestComposition composition = plan == null ? null : singleContainerComposition(jobId, plan);
        try {
            final GradingManifest manifest = new GradingManifest(id,
                    new RunnerSpec(image,
                            new ManifestLimits(profile.cpus(), memoryMb, profile.pids(), timeoutSec,
                                    maxResultBytes, maxTarballBytes), kind),
                    new ManifestMaterial(base + "source.tar", base + "tests.tar", inputs.testsPath()),
                    suites(config, timeoutSec, plan),
                    base + "result",
                    composition,
                    null);
            wireSize.verify(manifest);
            return manifest;
        } catch (final IllegalArgumentException ex) {
            throw new ManifestUnavailableException(JOB + jobId + ": " + ex.getMessage(), ex);
        }
    }

    // A v2 job runs its selected components in one container built from one folder of the student's repository:
    // the source_root they share, written only when it is not the repository root so every other v2 manifest stays
    // byte-identical. Components that disagree on it make the job ungradable instead of choosing a folder for them.
    private static ManifestComposition singleContainerComposition(final long jobId, final CompositionPlan plan) {
        final String sourceRoot;
        try {
            sourceRoot = plan.sharedSourceRoot();
        } catch (final InvalidCompositionPlanException ex) {
            throw new ManifestUnavailableException(JOB + jobId + INVALID_COMPOSITION + ex.violation()
                    + " (a schema_version 2 job grades its selected components from one source_root)", ex);
        }
        return new ManifestComposition(plan.componentIds(), plan.selectedComponentIds(),
                ".".equals(sourceRoot) ? null : sourceRoot);
    }

    private GradingManifest buildComponentManifest(final String id, final String base,
                                                   final ManifestInputs inputs, final CompositionPlan plan,
                                                   final GradingConfig config, final GradingLimits yml,
                                                   final int timeoutSec, final int memoryMb,
                                                   final ManifestProfile profile) {
        final Map<String, ComponentRuntime> runtimes;
        try {
            runtimes = ServiceStackPolicy.perComponent(plan, inputs.profileId(), profile.kind(),
                    maxGradedComponents);
        } catch (final InvalidCompositionPlanException ex) {
            throw new ManifestUnavailableException(JOB + inputs.jobId() + INVALID_COMPOSITION + ex.violation(),
                    ex);
        }
        final List<ManifestComponentSpec> specs = new ArrayList<>();
        for (final String componentId : plan.componentIds()) {
            if (!plan.isGraded(componentId)) {
                specs.add(new ManifestComponentSpec(componentId));
                continue;
            }
            final ComponentRuntime runtime = runtimes.get(componentId);
            final RunnerSpec runnerSpec = componentRunnerSpec(inputs, profile, componentId, runtime,
                    yml, timeoutSec, memoryMb);
            final String sourceRoot = plan.sourceRootOf(componentId);
            final String testsRoot = "tests/components/" + componentId;
            final List<String> dependsOn = plan.dependenciesOf(componentId);
            specs.add(new ManifestComponentSpec(componentId, sourceRoot, testsRoot, dependsOn, runnerSpec));
        }
        try {
            final GradingManifest manifest = new GradingManifest(id,
                    null,
                    new ManifestMaterial(base + "source.tar", base + "tests.tar", inputs.testsPath()),
                    suites(config, timeoutSec, plan),
                    base + "result",
                    null,
                    specs);
            wireSize.verify(manifest);
            return manifest;
        } catch (final IllegalArgumentException ex) {
            throw new ManifestUnavailableException(JOB + inputs.jobId() + ": " + ex.getMessage(), ex);
        }
    }

    private RunnerSpec componentRunnerSpec(final ManifestInputs inputs, final ManifestProfile profile,
                                           final String componentId, final ComponentRuntime runtime,
                                           final GradingLimits yml, final int timeoutSec, final int memoryMb) {
        if (runtime.profileId().equals(inputs.profileId())) {
            final ManifestLimits limits = new ManifestLimits(profile.cpus(), memoryMb, profile.pids(),
                    timeoutSec, maxResultBytes, maxTarballBytes);
            return new RunnerSpec(profile.image(), limits, runtime.kind());
        }
        final ToolSnapshot snapshot = inputs.componentToolSnapshots().get(componentId);
        if (snapshot == null) {
            throw new ManifestUnavailableException(JOB + inputs.jobId()
                    + ": missing frozen tool snapshot for component '" + componentId + "'");
        }
        // A grading.yml override is validated against the JOB profile's maximum at accept time (GradingLimits),
        // not against a differing component's own maximum, which is only known here. Bound it to the component's
        // own frozen maximum so an override meant for the job profile can never exceed what this component's
        // catalog profile allows (review of #744).
        final int ownTimeoutSec = ComponentRunBudget.ownTimeoutSec(yml, snapshot);
        final int ownMemoryMb = Math.min(
                yml != null && yml.memoryMb() != null ? yml.memoryMb() : snapshot.memoryMb(),
                snapshot.maxMemoryMb());
        final ManifestLimits limits = new ManifestLimits(snapshot.cpus(), ownMemoryMb, snapshot.pids(),
                ownTimeoutSec, maxResultBytes, maxTarballBytes);
        return new RunnerSpec(snapshot.image(), limits, runtime.kind());
    }

    // A damaged snapshot is a job that cannot be graded (the documented ManifestUnavailable path), not a 500.
    private ManifestInputs findInputs(final long jobId) {
        try {
            return source.find(jobId).orElseThrow(() -> new GradingJobNotFoundException(jobId));
        } catch (final ToolSnapshotUnreadableException ex) {
            throw new ManifestUnavailableException(JOB + jobId + ": " + ex.getMessage(), ex);
        }
    }

    private static ManifestProfile fromSnapshot(final ManifestInputs inputs, final ToolSnapshot snapshot) {
        if (inputs.runnerImage() == null) {
            throw new ManifestUnavailableException(JOB + inputs.jobId() + ": a snapshotted job has no runner_image");
        }
        return new ManifestProfile(inputs.runnerImage(), snapshot.cpus(), snapshot.pids(), snapshot.timeoutSec(),
                snapshot.memoryMb(), runnerKind(snapshot));
    }

    // The runtime of the profile, read from the syntax name SelectorSyntax.of(profile) froze; a snapshot frozen
    // before the field (null) is a Java runner.
    private static RunnerKind runnerKind(final ToolSnapshot snapshot) {
        return TestRuntime.fromSnapshot(snapshot.selectorSyntax()).kind();
    }

    /**
     * What the manifest takes from the tool, and the snapshot still to freeze when this build is the first
     * claim of a legacy row.
     *
     * @param profile image and default limits the manifest is built with
     * @param inputs what the job was read with
     * @param pendingFreeze the snapshot to freeze with this build, null when nothing is left to freeze
     */
    private record Tool(ManifestProfile profile, ManifestInputs inputs, ToolSnapshot pendingFreeze) {
    }

    private Tool resolveTool(final ManifestInputs inputs) {
        final ToolSnapshot snapshot = inputs.toolSnapshot();
        if (snapshot != null) {
            return new Tool(fromSnapshot(inputs, snapshot), inputs, null);
        }
        final GradingProfile live = catalog.find(inputs.profileId())
                .orElseThrow(() -> new ManifestUnavailableException(JOB + inputs.jobId()
                        + ": no manifest profile configured for '" + inputs.profileId() + "'"));
        final ManifestProfile liveManifest = live.toManifestProfile();
        if (inputs.runnerImage() == null) {
            return new Tool(liveManifest, inputs, ToolSnapshot.of(live));
        }
        return new Tool(new ManifestProfile(inputs.runnerImage(), liveManifest.cpus(), liveManifest.pids(),
                liveManifest.defaultTimeoutSec(), liveManifest.defaultMemoryMb(), liveManifest.kind()), inputs, null);
    }

    // The snapshot comes from the same catalog read the manifest uses. When a racing build froze the row first,
    // its values win, so this manifest and the stored columns never disagree.
    private ManifestProfile freezeAtFirstClaim(final Tool tool) {
        final long jobId = tool.inputs().jobId();
        if (source.freezeLegacyTool(jobId, tool.pendingFreeze())) {
            return tool.profile();
        }
        final ManifestInputs frozen = findInputs(jobId);
        return frozen.toolSnapshot() != null ? fromSnapshot(frozen, frozen.toolSnapshot()) : tool.profile();
    }

    private GradingConfig readConfig(final ManifestInputs inputs) {
        final String json = inputs.gradingConfigJson();
        if (json == null || json.isBlank()) {
            throw new ManifestUnavailableException(JOB + inputs.jobId() + ": grading_config is absent");
        }
        try {
            final Object tree = JSON.readValue(json, Object.class);
            return parser.parseStored(new Yaml().dump(tree));
        } catch (final JsonProcessingException | GradingParseException ex) {
            throw new ManifestUnavailableException(
                    JOB + inputs.jobId() + ": grading_config is unreadable: " + ex.getMessage(), ex);
        }
    }

    // The plan comes from the job's persisted inputs (tests tarball + grading_config); a broken composition is
    // a job that cannot be graded, never a v1 manifest.
    private CompositionPlan planOf(final long jobId) {
        try {
            return plans.planOf(jobId).orElse(null);
        } catch (final InvalidCompositionPlanException ex) {
            throw new ManifestUnavailableException(JOB + jobId + INVALID_COMPOSITION + ex.violation(), ex);
        } catch (final TarballEntryException ex) {
            throw new ManifestUnavailableException(JOB + jobId + ": composition plan: tests tarball unreadable", ex);
        }
    }

    // A web service job is the one whose evaluated component declared a service stack; any other job keeps the kind
    // of its profile. A stack the job cannot run is a job that cannot be graded, never a console job.
    private static RunnerKind runnerKindOf(final ManifestInputs inputs, final CompositionPlan plan,
                                           final RunnerKind profileKind) {
        try {
            return ServiceStackPolicy.runnerKind(plan, inputs.profileId(), profileKind);
        } catch (final InvalidCompositionPlanException ex) {
            throw new ManifestUnavailableException(JOB + inputs.jobId() + INVALID_COMPOSITION + ex.violation(),
                    ex);
        }
    }

    private static List<ManifestSuite> suites(final GradingConfig config, final int timeoutSec,
                                              final CompositionPlan plan) {
        final int suiteTimeout = Math.min(timeoutSec, ManifestSuite.MAX_TIMEOUT_SECONDS);
        return config.getSuites().stream()
                .map(suite -> new ManifestSuite(suite.getId(), suite.getSelect().getClasses(),
                        methodsOf(suite.getSelect()), suiteTimeout,
                        plan == null ? null : plan.componentOf(suite.getId()).orElse(null)))
                .toList();
    }

    // M3: methods are never dropped; with more than one class ManifestSuite rejects them (the job is unavailable).
    @SuppressWarnings("PMD.ReturnEmptyCollectionRatherThanNull")
    private static List<String> methodsOf(final GradingSelect select) {
        final List<String> methods = select.getMethods();
        if (methods == null || methods.isEmpty()) {
            return null;
        }
        return methods;
    }

    private static String sanitize(final String text) {
        return text == null ? null : text.replaceAll("\\p{Cntrl}", "?");
    }
}
