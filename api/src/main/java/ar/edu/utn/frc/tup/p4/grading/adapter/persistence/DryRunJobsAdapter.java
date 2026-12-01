package ar.edu.utn.frc.tup.p4.grading.adapter.persistence;

import ar.edu.utn.frc.tup.p4.executions.domain.DryRunDraft;
import ar.edu.utn.frc.tup.p4.executions.domain.DryRunOutcome;
import ar.edu.utn.frc.tup.p4.executions.domain.DryRunSuiteScore;
import ar.edu.utn.frc.tup.p4.executions.domain.DryRunView;
import ar.edu.utn.frc.tup.p4.executions.domain.GradingJobState;
import ar.edu.utn.frc.tup.p4.executions.domain.port.DryRunRegistry;
import ar.edu.utn.frc.tup.p4.grading.adapter.persistence.GradingJobRepository.DryRunRow;
import ar.edu.utn.frc.tup.p4.grading.adapter.AgentResultStatus;
import ar.edu.utn.frc.tup.p4.grading.domain.config.GradingConfigParser;
import ar.edu.utn.frc.tup.p4.grading.domain.config.GradingParseException;
import ar.edu.utn.frc.tup.p4.grading.adapter.AgentResultReader;
import ar.edu.utn.frc.tup.p4.grading.domain.port.GradingProfileCatalog;
import ar.edu.utn.frc.tup.p4.grading.usecase.PipelineTargetResolver;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Inserts the PENDING dry-run rows of grading_job (HU-9.2-T3) and reads them
 * back (HU-9.2-T6). The coordinator takes any PENDING job, so the insert is
 * the dispatch.
 */
@Component
public final class DryRunJobsAdapter implements DryRunRegistry {

    /** Only an accepted result carries a score to recompute. */
    private static final String COMPLETED = GradingJobState.COMPLETED.name();

    /** Spring Data repository of {@code grading_job}. */
    private final GradingJobRepository repository;

    /** Reads the stored grading_config, as the result acceptance does. */
    private final GradingConfigParser parser;

    /** Catalog read once at accept to freeze the tool snapshot (HU-12.3-T2). */
    private final GradingProfileCatalog profiles;

    /** Resolves the execution target to use for the dry-run job. */
    private final PipelineTargetResolver targetResolver;

    /**
     * @param jobs Spring Data repository of {@code grading_job}
     * @param configParser reader of the stored grading_config
     * @param resolver resolver to determine the pipeline target
     * @param catalog catalog read once per accepted dry-run to freeze its tool snapshot
     */
    public DryRunJobsAdapter(final GradingJobRepository jobs, final GradingConfigParser configParser,
                             final PipelineTargetResolver resolver, final GradingProfileCatalog catalog) {
        this.profiles = Objects.requireNonNull(catalog, "catalog");
        this.repository = Objects.requireNonNull(jobs, "jobs");
        this.parser = Objects.requireNonNull(configParser, "configParser");
        this.targetResolver = Objects.requireNonNull(resolver, "resolver");
    }

    @Override
    public void insertPending(final DryRunDraft draft) {
        final long targetId = targetResolver.targetIdAtCreation(draft.inputs().tests().repo(),
                draft.inputs().testsPath(), draft.organizationId());
        final GradingJobEntity job = GradingJobEntity.pendingDryRun(draft, targetId);
        // HU-12.3-T2: read once in the accept transaction; a profile missing here fails the accept.
        job.freezeToolSnapshot(ToolSnapshotAtAccept.of(profiles, draft.profileId()));
        repository.save(job);
    }

    @Override
    public Optional<DryRunView> findById(final UUID dryRunId, final UUID organizationId) {
        return repository.findDryRunByIdAndOrganizationId(dryRunId, organizationId).map(row -> new DryRunView(
                row.getExecutionId(), row.getState(), row.getConfigSha256(), row.getCreatedAt(), row.getCompletedAt(),
                row.getRequestedBy(), new DryRunOutcome(row.getResult(), row.getScoreEarned(), row.getScoreMax(),
                suiteScoresOf(row)), row.getFailureCause()));
    }

    /**
     * Only the total is stored, so the score of each suite is recomputed the
     * way ReceiveGradingResult computed the total.
     * @param row the stored dry-run
     * @return the score of each suite; empty when there is nothing to score
     */
    private List<DryRunSuiteScore> suiteScoresOf(final DryRunRow row) {
        if (!COMPLETED.equals(row.getState()) || row.getGradingConfig() == null
                || !AgentResultStatus.isScored(row.getResult())) {
            return List.of();
        }
        try {
            return AgentResultReader.score(parser.parseStored(row.getGradingConfig()), row.getResult())
                    .suites().stream()
                    .map(s -> new DryRunSuiteScore(s.suiteId(), s.earned(), s.max(), s.passedTests(),
                            s.totalTests()))
                    .toList();
        } catch (GradingParseException ex) {
            // A config that no longer parses still lets the teacher see the run.
            return List.of();
        }
    }
}
