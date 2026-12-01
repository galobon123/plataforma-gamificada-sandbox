package ar.edu.utn.frc.tup.p4.grading.adapter;

import ar.edu.utn.frc.tup.p4.executions.domain.ExecutionStatus;
import ar.edu.utn.frc.tup.p4.executions.domain.GradingJobState;
import ar.edu.utn.frc.tup.p4.grading.adapter.metrics.GradingCoordinatorMetrics;
import ar.edu.utn.frc.tup.p4.grading.adapter.persistence.GradingJobRepository;
import ar.edu.utn.frc.tup.p4.grading.adapter.persistence.GradingJobRepository.ReceivedJobRow;
import ar.edu.utn.frc.tup.p4.grading.domain.InvalidAgentResultException;
import ar.edu.utn.frc.tup.p4.grading.domain.StaleClaimException;
import ar.edu.utn.frc.tup.p4.grading.domain.composition.CompositionGradeGate;
import ar.edu.utn.frc.tup.p4.grading.domain.composition.CompositionPlan;
import ar.edu.utn.frc.tup.p4.grading.domain.composition.CompositionPlanSource;
import ar.edu.utn.frc.tup.p4.grading.domain.composition.GradeReadiness;
import ar.edu.utn.frc.tup.p4.grading.domain.composition.InvalidCompositionPlanException;
import ar.edu.utn.frc.tup.p4.grading.domain.composition.PlanConfigCheck;
import ar.edu.utn.frc.tup.p4.grading.domain.composition.ResultCheck;
import ar.edu.utn.frc.tup.p4.grading.domain.composition.ResultRejection;
import ar.edu.utn.frc.tup.p4.grading.domain.config.GradingConfig;
import ar.edu.utn.frc.tup.p4.grading.domain.config.GradingConfigParser;
import ar.edu.utn.frc.tup.p4.grading.domain.scoring.ScoreResult;
import ar.edu.utn.frc.tup.p4.grading.usecase.TarballEntryException;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.Objects;
import java.util.Optional;

/**
 * The agent delivered its result (HU-2.3-T4/T5): decides the score and
 * hands it to {@link GradingJobService#acceptResult}, which stores it and
 * closes the execution (one {@code ExecutionCompleted}) atomically.
 */
@Service
@SuppressWarnings("PMD.CognitiveComplexity")
public class ReceiveGradingResult {

    /** Reads the job state, the claiming run and the stored config. */
    private final GradingJobRepository repository;

    /** Atomic acceptance and execution close. */
    private final GradingJobService service;

    /** Rebuilds the config from the stored JSON. */
    private final GradingConfigParser parser;

    /** Metrics recorder for coordinator, job latencies, and execution results. */
    private final GradingCoordinatorMetrics metrics;

    /** Logs why a composition result was not graded; the detail is fixed text, never the result body. */
    private static final Logger LOG = LoggerFactory.getLogger(ReceiveGradingResult.class);

    /** Finds the composition plan of a job, empty for a v1 job. */
    private final CompositionPlanSource plans;

    /**
     * @param jobRepository reads the job
     * @param jobService accepts the result and closes the execution
     * @param configParser rebuilds the grading config
     * @param coordinatorMetrics records coordinator, job metrics, and execution results
     * @param planSource finds the composition plan of a job
     */
    @Autowired
    public ReceiveGradingResult(final GradingJobRepository jobRepository,
                                final GradingJobService jobService,
                                final GradingConfigParser configParser,
                                final GradingCoordinatorMetrics coordinatorMetrics,
                                final CompositionPlanSource planSource) {
        this.repository = jobRepository;
        this.service = jobService;
        this.parser = configParser;
        this.metrics = coordinatorMetrics;
        this.plans = planSource;
    }

    /**
     * Constructor of a flow where no job is a composition.
     *
     * @param jobRepository reads the job
     * @param jobService accepts the result and closes the execution
     * @param configParser rebuilds the grading config
     * @param coordinatorMetrics records coordinator, job metrics, and execution results
     */
    public ReceiveGradingResult(final GradingJobRepository jobRepository,
                                final GradingJobService jobService,
                                final GradingConfigParser configParser,
                                final GradingCoordinatorMetrics coordinatorMetrics) {
        this(jobRepository, jobService, configParser, coordinatorMetrics, jobId -> Optional.empty());
    }

    /**
     * Legacy constructor for testing without metrics.
     *
     * @param jobRepository reads the job
     * @param jobService accepts the result and closes the execution
     * @param configParser rebuilds the grading config
     */
    public ReceiveGradingResult(final GradingJobRepository jobRepository,
                                final GradingJobService jobService,
                                final GradingConfigParser configParser) {
        this(jobRepository, jobService, configParser, null);
    }

    /**
     * Scores and accepts the result; a repeat from the same run is a no-op.
     * Unreadable JSON is rejected first (defense in depth, HU-3.1-T5).
     *
     * @param jobId the job the result belongs to
     * @param claimedRunId the run delivering the result
     * @param resultJson the result JSON of the agent
     */
    public void receive(final long jobId, final String claimedRunId, final String resultJson) {
        if (!AgentResultStatus.isReadable(resultJson)) {
            throw new InvalidAgentResultException("The delivered result is not a readable JSON object");
        }
        // Do not call this inside an outer transaction (HU-3.1-T2 controller):
        // acceptResult is @Transactional and the retry below relies on
        // catching its StaleClaimException. In an outer transaction that
        // exception marks it rollback-only and ends in UnexpectedRollbackException.
        final ReceivedJobRow job = repository.findReceivedJob(jobId)
                .orElseThrow(() -> new StaleClaimException("Grading job " + jobId + " does not exist"));
        if (GradingJobState.COMPLETED.name().equals(job.getState()) && Objects.equals(claimedRunId, job.getClaimedRunId())) {
            return;
        }
        if (!GradingJobState.RUNNING.name().equals(job.getState()) || !Objects.equals(claimedRunId, job.getClaimedRunId())) {
            throw new StaleClaimException("Grading job " + jobId + " is not running for run " + claimedRunId);
        }
        // Issue #555: the first INFRA_ERROR with a cause a second run can fix is requeued, not
        // closed; the second one (or any other cause) is final. If the requeue loses a race the
        // normal acceptance below decides, with its own stale-claim handling.
        if (job.getInfraRetryCount() == 0 && AgentResultStatus.isRetryableInfraError(resultJson)
                && service.retryInfraError(jobId, claimedRunId)) {
            record(job, resultJson);
            return;
        }
        // TIMEOUT and OOM are scored on purpose (D1): tests missing from the
        // result count as NOT_RUN (HU-4.2-T3). Timeouts caused by host saturation
        // (cpu.pressure >= 30%) or container wall clock are reported as INFRA_ERROR
        // with cause wall_clock_exceeded (HU-12.1-T1), which is retryable and never scored.
        ScoreResult score = null;
        if (AgentResultStatus.isScored(resultJson)) {
            final GradingConfig config = parser.parseStored(job.getGradingConfig());
            final CompositionRefusal refusal = refusalOf(jobId, config, resultJson);
            if (refusal != null) {
                refuse(job, jobId, claimedRunId, refusal);
                return;
            }
            score = AgentResultReader.score(config, resultJson);
        }
        accept(job, jobId, claimedRunId, resultJson, score);
    }

    // v1 (no plan, no schema_version) is the unchanged lenient read. Anything versioned, or any job with a plan,
    // must pass the strict v2 check and the per-component readiness gate; otherwise nothing is scored (fail closed)
    // and the job closes as an infrastructure outcome. The points always come from grading.yml.
    private CompositionRefusal refusalOf(final long jobId, final GradingConfig config, final String resultJson) {
        final Optional<CompositionPlan> plan;
        try {
            plan = plans.planOf(jobId);
        } catch (InvalidCompositionPlanException ex) {
            return CompositionRefusal.contract("composition plan: " + ex.violation());
        } catch (TarballEntryException ex) {
            return CompositionRefusal.contract("composition plan: tests tarball unreadable");
        }
        if (plan.isEmpty()) {
            return AgentResultReader.declaresSchemaVersion(resultJson)
                    ? CompositionRefusal.contract("no composition plan: " + ResultRejection.UNSUPPORTED_RESULT_VERSION)
                    : null;
        }
        try {
            PlanConfigCheck.require(plan.get(), config);
        } catch (InvalidCompositionPlanException ex) {
            return CompositionRefusal.contract("composition plan: " + ex.violation());
        }
        // TIMEOUT and OOM stop the runner before it reports suites (D1): only the version is checked, and the
        // tests it did not report count as NOT_RUN, exactly as in v1. Only a COMPLETED result is judged per suite.
        if (AgentResultStatus.of(resultJson) != ExecutionStatus.COMPLETED) {
            return AgentResultReader.declaresSupportedCompositionVersion(resultJson) ? null
                    : CompositionRefusal.contract("composition result: " + ResultRejection.UNSUPPORTED_RESULT_VERSION);
        }
        final ResultCheck check = AgentResultReader.checkAgainstPlan(plan.get(), resultJson);
        if (!check.accepted()) {
            return CompositionRefusal.contract("composition result: " + check.rejection());
        }
        final GradeReadiness readiness = CompositionGradeGate.assess(plan.get(), AgentResultReader.normalized(resultJson),
                AgentResultReader.componentsWithoutSuites(resultJson));
        return readiness.gradable() ? null : CompositionRefusal.unavailable(readiness);
    }

    // A component without usable evidence takes the one automatic retry of a retryable INFRA_ERROR (issue #555);
    // otherwise, and for a contract violation, the job closes as INFRA_ERROR with no score.
    private void refuse(final ReceivedJobRow job, final long jobId, final String claimedRunId,
                        final CompositionRefusal refusal) {
        final String infraError = refusal.infraErrorResult();
        if (refusal.unavailable() && job.getInfraRetryCount() == 0 && service.retryInfraError(jobId, claimedRunId)) {
            LOG.warn("Job {} composition result not gradable, requeued once: {}", jobId, refusal.detail());
            record(job, infraError);
            return;
        }
        LOG.warn("Job {} composition result not gradable, closed as INFRA_ERROR: {}", jobId, refusal.detail());
        accept(job, jobId, claimedRunId, infraError, null);
    }

    private void accept(final ReceivedJobRow job, final long jobId, final String claimedRunId,
                        final String resultJson, final ScoreResult score) {
        try {
            service.acceptResult(jobId, claimedRunId, resultJson,
                    score == null ? null : score.earned(), score == null ? null : score.max());
        } catch (StaleClaimException stale) {
            // Only for the race of two concurrent deliveries: both read
            // RUNNING, one wins the UPDATE and the other lands here. The
            // row now tells it: COMPLETED by this very run is a repeat.
            if (!alreadyAcceptedBy(jobId, claimedRunId)) {
                throw stale;
            }
            return;
        }
        record(job, resultJson);
    }

    private void record(final ReceivedJobRow job, final String resultJson) {
        if (metrics != null) {
            final ExecutionStatus executionStatus = AgentResultStatus.of(resultJson);
            final String reportedCause = AgentResultStatus.causeCodeOf(resultJson);
            final String cause = reportedCause.isBlank() ? "none" : reportedCause;
            metrics.recordJobLatency(job.getCreatedAt(), job.getClaimedAt(), executionStatus.name());
            metrics.recordResult(job.getExecutorKind(), executionStatus.name(), cause);
        }
    }

    private boolean alreadyAcceptedBy(final long jobId, final String runId) {
        return repository.findReceivedJob(jobId)
                .filter(row -> GradingJobState.COMPLETED.name().equals(row.getState()) && Objects.equals(runId, row.getClaimedRunId()))
                .isPresent();
    }
}
