package ar.edu.utn.frc.tup.p4.grading.usecase;

import ar.edu.utn.frc.tup.p4.executions.domain.FailureCause;
import ar.edu.utn.frc.tup.p4.executions.domain.GradingInputs;
import ar.edu.utn.frc.tup.p4.grading.domain.DispatchReceipt;
import ar.edu.utn.frc.tup.p4.grading.domain.DispatchRecord;
import ar.edu.utn.frc.tup.p4.grading.domain.GradingJob;
import ar.edu.utn.frc.tup.p4.grading.domain.TargetOption;
import ar.edu.utn.frc.tup.p4.grading.domain.composition.ComponentRuntime;
import ar.edu.utn.frc.tup.p4.grading.domain.composition.CompositionPlan;
import ar.edu.utn.frc.tup.p4.grading.domain.composition.InvalidCompositionPlanException;
import ar.edu.utn.frc.tup.p4.grading.domain.composition.PlanViolation;
import ar.edu.utn.frc.tup.p4.grading.domain.config.GradingConfig;
import ar.edu.utn.frc.tup.p4.grading.domain.config.GradingConfigParser;
import ar.edu.utn.frc.tup.p4.grading.domain.config.GradingParseException;
import ar.edu.utn.frc.tup.p4.grading.domain.config.GradingProfileLimitPolicy;
import ar.edu.utn.frc.tup.p4.grading.domain.manifest.RunnerKind;
import ar.edu.utn.frc.tup.p4.grading.domain.port.DispatchInProgressException;
import ar.edu.utn.frc.tup.p4.grading.domain.port.DispatchMetrics;
import ar.edu.utn.frc.tup.p4.grading.domain.port.DownloadFailures;
import ar.edu.utn.frc.tup.p4.grading.domain.port.GradingJobWriter;
import ar.edu.utn.frc.tup.p4.grading.domain.port.GradingProfileCatalog;
import ar.edu.utn.frc.tup.p4.grading.domain.port.PermanentDispatchException;
import ar.edu.utn.frc.tup.p4.grading.domain.port.TransientDispatchException;
import ar.edu.utn.frc.tup.p4.grading.domain.profile.TestRuntime;
import ar.edu.utn.frc.tup.p4.grading.domain.profile.ToolSnapshot;
import ar.edu.utn.frc.tup.p4.grading.domain.profile.ToolSnapshotUnreadableException;
import ar.edu.utn.frc.tup.p4.grading.usecase.TarballDownloadDecision.Downloaded;
import ar.edu.utn.frc.tup.p4.grading.usecase.TarballDownloadDecision.Rejected;
import ar.edu.utn.frc.tup.p4.grading.usecase.TarballDownloadDecision.Retryable;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

/**
 * The coordinator step for one PENDING job (HU-2.3-T3, HU-10.2-T2). A
 * retryable failure leaves the job PENDING for the next cycle; a permanent
 * one marks it INFRA_FAILED, never a zero grade. The dispatch goes to the
 * job's own destination through the {@link PipelineRouter} registry.
 */
// A coordinator orchestrates many collaborators by nature (download, parse, route, dispatch, retry, freeze
// catalog data); that is the high ATFD this metric reads as a God Class, not poor cohesion within this step.
@SuppressWarnings("PMD.GodClass")
public final class PendingJobStep {

    /** Class logger. */
    private static final Logger LOG = LoggerFactory.getLogger(PendingJobStep.class);

    /** File name of the grading config inside the tests folder. */
    private static final String GRADING_YML = "grading.yml";

    /** Turns the validated YAML into the JSON the {@code grading_config} column holds. */
    private static final ObjectMapper JSON = new ObjectMapper();

    /** Default wait duration when a dispatch is in progress without an explicit duration (#440). */
    private static final Duration DEFAULT_IN_PROGRESS_WAIT = Duration.ofSeconds(5);

    /** Downloads the two tarballs. */
    private final TarballDownloader downloader;

    /** Validates the {@code grading.yml} read from the tests tarball. */
    private final GradingConfigParser parser;

    /** Picks the adapter for the job's destination. */
    private final PipelineRouter router;

    /** Resolves the target assigned to the challenge tuple. */
    private final PipelineTargetResolver targetResolver;

    /** Persists the outcome. */
    private final GradingJobWriter writer;

    /** Caps the download attempts of one job. */
    private final RetryPolicy retryPolicy;

    /** Caps the dispatch attempts of one job, apart from downloads (#422). */
    private final RetryPolicy dispatchRetryPolicy;

    /** Parks a job with no target and gives up on it after a while (#545). */
    private final NoTargetPolicy noTargetPolicy;

    /** Counts the jobs that fail because a tarball could not be downloaded (#461). */
    private final DownloadFailures downloadFailures;

    /** Observability port for dispatch attempts, exhausted retries and redispatches (#558). */
    private final DispatchMetrics dispatchMetrics;

    /** Time source for the state transitions. */
    private final Clock clock;

    /** Whether this deployment grades compositions; otherwise no agent can claim a v2 manifest. */
    private final boolean compositionEnabled;

    /** Whether this deployment grades per-component compositions (v3); otherwise it dispatches as v2. */
    private final boolean perComponentEnabled;

    /** Cap on selected components of a per-component job ({@code sandbox.composition.max-graded-components}). */
    private final int maxGradedComponents;

    /** Catalog read once per dispatch to freeze the profile of a component with its own stack (#725 PR-5b). */
    private final GradingProfileCatalog profiles;

    /**
     * @param tarballDownloader downloads the tarballs
     * @param configParser validates the {@code grading.yml}
     * @param pipelineRouter routes the dispatch to the job's destination
     * @param resolver challenge target resolver
     * @param outcomes persist the outcome, count the download failures, and record dispatch metrics
     * @param retryPolicies cap the download and the dispatch attempts of a job
     * @param timeSource time source for the transitions
     */
    public PendingJobStep(final TarballDownloader tarballDownloader, final GradingConfigParser configParser,
                          final PipelineRouter pipelineRouter, final PipelineTargetResolver resolver,
                          final JobOutcomePorts outcomes, final JobRetryPolicies retryPolicies,
                          final Clock timeSource) {
        this.compositionEnabled = false;
        this.perComponentEnabled = false;
        this.maxGradedComponents = 0;
        this.profiles = null;
        this.downloader = Objects.requireNonNull(tarballDownloader, "tarballDownloader");
        this.parser = Objects.requireNonNull(configParser, "configParser");
        this.router = Objects.requireNonNull(pipelineRouter, "pipelineRouter");
        this.targetResolver = Objects.requireNonNull(resolver, "resolver");
        Objects.requireNonNull(outcomes, "outcomes");
        this.writer = outcomes.writer();
        this.downloadFailures = outcomes.downloadFailures();
        this.dispatchMetrics = outcomes.dispatchMetrics();
        Objects.requireNonNull(retryPolicies, "retryPolicies");
        this.retryPolicy = retryPolicies.download();
        this.dispatchRetryPolicy = retryPolicies.dispatch();
        this.noTargetPolicy = retryPolicies.noTarget();
        this.clock = Objects.requireNonNull(timeSource, "timeSource");
    }

    private PendingJobStep(final PendingJobStep base, final boolean compositionGraded) {
        this.downloader = base.downloader;
        this.parser = base.parser;
        this.router = base.router;
        this.targetResolver = base.targetResolver;
        this.writer = base.writer;
        this.downloadFailures = base.downloadFailures;
        this.dispatchMetrics = base.dispatchMetrics;
        this.retryPolicy = base.retryPolicy;
        this.dispatchRetryPolicy = base.dispatchRetryPolicy;
        this.noTargetPolicy = base.noTargetPolicy;
        this.clock = base.clock;
        this.compositionEnabled = compositionGraded;
        this.perComponentEnabled = base.perComponentEnabled;
        this.maxGradedComponents = base.maxGradedComponents;
        this.profiles = base.profiles;
    }

    private PendingJobStep(final PendingJobStep base, final boolean perComponentGraded,
                          final int maxComponents, final GradingProfileCatalog catalog) {
        this.downloader = base.downloader;
        this.parser = base.parser;
        this.router = base.router;
        this.targetResolver = base.targetResolver;
        this.writer = base.writer;
        this.downloadFailures = base.downloadFailures;
        this.dispatchMetrics = base.dispatchMetrics;
        this.retryPolicy = base.retryPolicy;
        this.dispatchRetryPolicy = base.dispatchRetryPolicy;
        this.noTargetPolicy = base.noTargetPolicy;
        this.clock = base.clock;
        this.compositionEnabled = base.compositionEnabled;
        this.perComponentEnabled = perComponentGraded;
        this.maxGradedComponents = maxComponents;
        this.profiles = catalog;
    }

    /**
     * The same step for a deployment that does or does not grade compositions; a new step starts with it off.
     *
     * @param compositionGraded {@code sandbox.composition.enabled}
     * @return a step that dispatches composition jobs only when {@code compositionGraded} is true
     */
    public PendingJobStep withCompositionGrading(final boolean compositionGraded) {
        return new PendingJobStep(this, compositionGraded);
    }

    /**
     * The same step for a deployment that does or does not grade per-component compositions (#725); a new step
     * starts with it off. A job whose plan selects a component with its own stack needs {@code catalog} to freeze
     * that component's profile at dispatch, the same way the job's own profile is frozen at accept.
     *
     * @param perComponentGraded {@code sandbox.composition.per-component.enabled}
     * @param maxComponents {@code sandbox.composition.max-graded-components}
     * @param catalog the live grading profile catalog
     * @return a step that dispatches per-component jobs only when {@code perComponentGraded} is true
     */
    public PendingJobStep withPerComponentGrading(final boolean perComponentGraded, final int maxComponents,
                                                  final GradingProfileCatalog catalog) {
        return new PendingJobStep(this, perComponentGraded, maxComponents, catalog);
    }

    /**
     * Moves one PENDING job as far as it can go in this cycle.
     *
     * @param job the claimed job
     */
    public void process(final GradingJob job) {
        final GradingInputs inputs = Objects.requireNonNull(job.getInputs(), "job inputs");
        final ToolSnapshot frozen;
        try {
            frozen = job.getToolSnapshot();
        } catch (final ToolSnapshotUnreadableException ex) {
            // A damaged snapshot cannot be guessed: this job ends INFRA_FAILED, without a failure cause (none of
            // the wire causes fits, and the 'invalid_grading_config' one would blame the teacher), and the
            // next jobs of the batch go on. The reason stays in the log.
            failInfra(job, "unreadable tool snapshot: " + ex.getMessage());
            return;
        }
        final TargetOption target;
        try {
            // A redispatched job (HU-5.6-T8) goes to the other CI, not to its assignment.
            target = job.getRedispatchCount() > 0
                    ? targetResolver.resolveOtherKind(job.getJobId())
                    : targetResolver.resolve(inputs.tests().repo(), inputs.testsPath(),
                            job.getOrganizationId());
        } catch (final NoPipelineTargetAvailableException ex) {
            handleNoTarget(job, ex);
            return;
        }
        final TarballDownloadDecision source = downloader.download(inputs.source(), job.getOrganizationId());
        if (!(source instanceof Downloaded)) {
            handleNotDownloaded(job, source);
            return;
        }
        final TarballDownloadDecision tests = downloader.download(inputs.tests(), job.getOrganizationId());
        if (!(tests instanceof Downloaded testsTarball)) {
            handleNotDownloaded(job, tests);
            return;
        }
        final String configJson;
        Map<String, ToolSnapshot> componentSnapshots = Map.of();
        final Integer runBudgetSec;
        try {
            // A dry-run grades with its draft; a real job with the tests repository's file.
            final String yaml = job.isDryRun()
                    ? job.getDraftConfig()
                    : readGradingYml(testsTarball.tarball(), inputs.testsPath());
            final GradingConfig config = validate(job, frozen, yaml);
            // The plan is read back from these same persisted inputs at claim and at receive; a broken
            // composition is the teacher's configuration, refused here before anything runs. While composition
            // grading is off no agent can claim a v2 manifest, so the run is not even started.
            final Optional<CompositionPlan> plan = CompositionPlanReader.read(config, testsTarball.tarball(),
                    job.getComponentStacks());
            if (plan.isPresent() && !compositionEnabled) {
                failInfra(job, FailureCause.INVALID_GRADING_CONFIG, "composition grading is disabled");
                return;
            }
            if (shouldEnforcePerComponentSyntax(plan.orElse(null))) {
                // Per-component jobs decide each component's own runtime independently (#725); freezing their
                // catalog data here, once, keeps a later manifest build deterministic across replays, the same
                // guarantee the job's own tool_snapshot already gives v1/v2.
                componentSnapshots = freezeComponentSnapshots(job, plan.get(), frozen);
            } else {
                // A declared web stack the job cannot run is refused here, before any run is launched.
                ServiceStackPolicy.check(plan.orElse(null), job, config);
                // A v2 job grades its components from one source_root. Components that disagree on it can never
                // be claimed, so refuse them here instead of launching a build that only fails at claim.
                plan.ifPresent(CompositionPlan::sharedSourceRoot);
            }
            validateSelectorSyntax(config, plan.orElse(null), job, frozen, componentSnapshots);
            runBudgetSec = runBudgetOf(plan.orElse(null), config, frozen, componentSnapshots);
            configJson = toJson(yaml);
        } catch (final TarballEntryException | GradingParseException | JsonProcessingException ex) {
            failInfra(job, FailureCause.INVALID_GRADING_CONFIG, "invalid grading.yml: " + ex.getMessage());
            return;
        } catch (final InvalidCompositionPlanException ex) {
            failInfra(job, FailureCause.INVALID_GRADING_CONFIG, "invalid composition: " + ex.violation());
            return;
        }
        dispatch(job, target, ((Downloaded) source).tarball(), testsTarball.tarball(),
                new DispatchPlan(configJson, componentSnapshots, runBudgetSec));
    }

    // The job's own kind is derived from its frozen snapshot, never the live catalog, so it stays the one the
    // job was accepted with. Only a component with its own stack needs a fresh catalog read; one profile is
    // read at most once per distinct id, even when several components share it.
    private Map<String, ToolSnapshot> freezeComponentSnapshots(final GradingJob job, final CompositionPlan plan,
                                                               final ToolSnapshot frozenTool) {
        if (frozenTool == null) {
            throw new InvalidCompositionPlanException(PlanViolation.STACK_PROFILE_UNAVAILABLE);
        }
        final RunnerKind jobKind = TestRuntime.fromSnapshot(frozenTool.selectorSyntax()).kind();
        final Map<String, ComponentRuntime> runtimes =
                ServiceStackPolicy.perComponent(plan, job.getProfileId(), jobKind, maxGradedComponents);
        final Map<String, ToolSnapshot> resolvedByProfile = new LinkedHashMap<>();
        final Map<String, ToolSnapshot> snapshots = new LinkedHashMap<>();
        for (final Map.Entry<String, ComponentRuntime> entry : runtimes.entrySet()) {
            final String profileId = entry.getValue().profileId();
            if (profileId.equals(job.getProfileId())) {
                continue;
            }
            snapshots.put(entry.getKey(), resolvedByProfile.computeIfAbsent(profileId, this::freezeProfile));
        }
        return snapshots;
    }

    private ToolSnapshot freezeProfile(final String profileId) {
        return profiles.find(profileId).map(ToolSnapshot::of)
                .orElseThrow(() -> new InvalidCompositionPlanException(PlanViolation.STACK_PROFILE_UNAVAILABLE));
    }

    private boolean shouldEnforcePerComponentSyntax(final CompositionPlan plan) {
        return plan != null && perComponentEnabled && plan.selectedComponentIds().stream()
                .allMatch(componentId -> plan.declaredSourceRootOf(componentId).isPresent());
    }

    // Only a job that will get a v3 manifest has a run budget; the dispatch sizes its token with it. It is computed
    // by the function the manifest uses, from the same limits and frozen profiles.
    private Integer runBudgetOf(final CompositionPlan plan, final GradingConfig config,
                                final ToolSnapshot frozen, final Map<String, ToolSnapshot> componentSnapshots) {
        return shouldEnforcePerComponentSyntax(plan)
                ? ComponentRunBudget.of(plan, config.getLimits(), frozen.timeoutSec(), componentSnapshots)
                : null;
    }

    private void validateSelectorSyntax(final GradingConfig config, final CompositionPlan plan,
                                        final GradingJob job, final ToolSnapshot frozen,
                                        final Map<String, ToolSnapshot> componentSnapshots) {
        if (plan == null) {
            return;
        }
        if (shouldEnforcePerComponentSyntax(plan)) {
            ComponentSelectorSyntaxValidator.validate(config, plan, job, frozen, componentSnapshots, profiles);
        } else {
            ComponentSelectorSyntaxValidator.validateForJobProfile(config, job, frozen, profiles);
        }
    }

    // #545: a job with no target is parked, never retried hot, so it cannot starve the
    // claim; past its patience it ends INFRA_FAILED and frees the student's slot.
    private void handleNoTarget(final GradingJob job, final NoPipelineTargetAvailableException ex) {
        final Instant createdAt = job.getCreatedAt();
        if (createdAt != null && !clock.instant().isBefore(createdAt.plus(noTargetPolicy.maxAge()))) {
            LOG.warn("Job abandoned without a pipeline target: jobId={} executionId={} challenge={}:{} age={}",
                    job.getJobId(), job.getExecutionId(), job.getInputs().tests().repo(),
                    job.getInputs().testsPath(), Duration.between(createdAt, clock.instant()));
            failInfra(job, "no pipeline target available for " + noTargetPolicy.maxAge() + ": " + ex.getMessage());
            return;
        }
        final boolean parked = writer.parkPending(job, noTargetPolicy.backoff());
        LOG.warn("Job {} parked {} (written={}): no pipeline target available: {}",
                job.getJobId(), noTargetPolicy.backoff(), parked, ex.getMessage());
    }

    private void dispatch(final GradingJob job, final TargetOption target, final byte[] sourceTarball,
                          final byte[] testsTarball, final DispatchPlan plan) {
        final DispatchReceipt receipt;
        try {
            receipt = router.dispatch(job, target.id(), plan.runBudgetSec());
            dispatchMetrics.recordAttempt(target.kind(), "ok");
        } catch (final DispatchInProgressException ex) {
            // Ends by itself (live lease, queued CI item): no attempt spent.
            // Parks the job so the coordinator does not reclaim it continuously (#440).
            final Duration wait = ex.getWaitDuration() != null
                    ? ex.getWaitDuration()
                    : DEFAULT_IN_PROGRESS_WAIT;
            final boolean parked = writer.parkPending(job, wait);
            LOG.info("Job {} stays PENDING (parked={}): dispatch still under way: {}",
                    job.getJobId(), parked, ex.getMessage());
            return;
        } catch (final TransientDispatchException ex) {
            dispatchMetrics.recordAttempt(target.kind(), "transient");
            retryDispatch(job, target, ex);
            return;
        } catch (final PermanentDispatchException ex) {
            dispatchMetrics.recordAttempt(target.kind(), "permanent");
            failInfra(job, FailureCause.DOWNLOAD_REJECTED, "dispatch rejected: " + ex.getMessage());
            return;
        }
        job.markDispatched(clock.instant());
        final boolean written = writer.markDispatched(job, new DispatchRecord(
                sourceTarball, testsTarball, plan.configJson(), target.id(), receipt.workflowRunId(),
                plan.componentSnapshots()));
        // The claim holds the row lock for this whole transaction (issue 306), so the
        // PENDING guard of the write cannot lose a race; kept as a cheap safety net.
        if (!written) {
            LOG.error("Job {} is no longer PENDING but the CI run {} already started; the write was skipped",
                    job.getJobId(), receipt.workflowRunId());
        }
    }

    // HU-12.3-T2: a job accepted with a snapshot is checked against the maxima it froze, so a later catalog change
    // (a lower maximum, a deactivated profile) cannot reject it. A legacy row has none and uses the live catalog.
    private GradingConfig validate(final GradingJob job, final ToolSnapshot frozen, final String yaml) {
        if (frozen == null) {
            return parser.validateAndParse(yaml);
        }
        return parser.validateAndParse(yaml, GradingProfileLimitPolicy.frozen(job.getProfileId(), frozen));
    }


    private static String readGradingYml(final byte[] tarball, final String testsPath) {
        return new String(
                TarballEntryReader.read(tarball, gradingYmlPath(testsPath), GradingConfig.MAX_YAML_BYTES),
                StandardCharsets.UTF_8);
    }

    // tests_path is a folder; the config is the grading.yml inside it.
    private static String gradingYmlPath(final String testsPath) {
        final String folder = testsPath.replaceAll("/+$", "");
        return folder.isEmpty() ? GRADING_YML : folder + "/" + GRADING_YML;
    }

    private static String toJson(final String yaml) throws JsonProcessingException {
        return JSON.writeValueAsString(new Yaml(new SafeConstructor(new LoaderOptions())).load(yaml));
    }

    private void handleNotDownloaded(final GradingJob job, final TarballDownloadDecision decision) {
        if (decision instanceof Rejected rejected) {
            failDownload(job, FailureCause.DOWNLOAD_REJECTED, "download rejected: " + rejected.kind() + " " + rejected.reason());
            return;
        }
        if (decision instanceof Retryable retryable) {
            retryDownload(job, retryable);
        }
    }

    private void retryDownload(final GradingJob job, final Retryable retryable) {
        final RetryOutcome outcome = retryPolicy.next(job.getRetryCount(), retryable.retryAfterSeconds());
        if (outcome instanceof RetryOutcome.GiveUp giveUp) {
            failDownload(job, FailureCause.DOWNLOAD_FAILED,
                    "download retries exhausted: " + giveUp.reason() + " (" + retryable.reason() + ")");
            return;
        }
        final boolean counted = writer.incrementRetryCount(job, ((RetryOutcome.Wait) outcome).delay());
        LOG.info("Job {} stays PENDING (attempt counted={}): {}", job.getJobId(), counted, retryable.reason());
    }

    private void retryDispatch(final GradingJob job, final TargetOption target,
                              final TransientDispatchException failure) {
        final RetryOutcome outcome = dispatchRetryPolicy.next(
                job.getDispatchRetryCount(), failure.getRetryAfterSeconds());
        if (outcome instanceof RetryOutcome.GiveUp giveUp) {
            if (switchToOtherCi(job, target)) {
                return;
            }
            dispatchMetrics.recordExhausted(target.kind());
            failInfra(job, FailureCause.DOWNLOAD_FAILED,
                    "dispatch retries exhausted: " + giveUp.reason() + " (" + failure.getMessage() + ")");
            return;
        }
        final boolean counted = writer.incrementDispatchRetryCount(job, ((RetryOutcome.Wait) outcome).delay());
        LOG.info("Job {} stays PENDING (dispatch attempt counted={}): dispatch failed transiently: {}",
                job.getJobId(), counted, failure.getMessage());
    }

    // HU-5.6-T8: once per job, a CI that cannot take the dispatch hands the job to the other kind.
    private boolean switchToOtherCi(final GradingJob job, final TargetOption target) {
        if (job.getRedispatchCount() > 0) {
            return false;
        }
        final TargetOption other;
        try {
            other = targetResolver.resolveOtherKind(job.getJobId());
        } catch (final NoPipelineTargetAvailableException ex) {
            LOG.info("Job {} cannot move to the other CI: {}", job.getJobId(), ex.getMessage());
            return false;
        }
        job.markRedispatched();
        final boolean written = writer.markRedispatchedFromPending(job);
        if (written) {
            dispatchMetrics.recordRedispatch(target.kind(), other.kind());
        }
        LOG.warn("Job {} dispatch retries exhausted; redispatching to the other CI {} (written={})",
                job.getJobId(), other.kind(), written);
        return true;
    }

    // Counted only when this step wins the write, so a lost race is not a second failure.
    private void failDownload(final GradingJob job, final FailureCause cause, final String reason) {
        if (failInfra(job, cause, reason)) {
            downloadFailures.recordFailure();
        }
    }

    private boolean failInfra(final GradingJob job, final String reason) {
        return failInfra(job, null, reason);
    }

    private boolean failInfra(final GradingJob job, final FailureCause cause, final String reason) {
        job.markInfraFailed(clock.instant(), cause, reason);
        final boolean written = writer.markInfraFailed(job);
        LOG.warn("Job {} INFRA_FAILED (written={}): {}", job.getJobId(), written, reason);
        return written;
    }

    // What the dispatch carries besides the tarballs: the config the run grades with, the catalog data frozen for
    // each component with its own profile, and the run budget (null for a job without a per-component run).
    private record DispatchPlan(String configJson, Map<String, ToolSnapshot> componentSnapshots,
                                Integer runBudgetSec) {
    }
}
