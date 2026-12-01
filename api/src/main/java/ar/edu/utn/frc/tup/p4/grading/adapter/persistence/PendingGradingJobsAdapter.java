package ar.edu.utn.frc.tup.p4.grading.adapter.persistence;

import ar.edu.utn.frc.tup.p4.executions.domain.AcceptedJobExtras;
import ar.edu.utn.frc.tup.p4.executions.domain.GradingInputs;
import ar.edu.utn.frc.tup.p4.executions.domain.PublicationIdentity;
import ar.edu.utn.frc.tup.p4.executions.domain.RepoRef;
import ar.edu.utn.frc.tup.p4.executions.domain.port.GradingJobRegistry;
import ar.edu.utn.frc.tup.p4.grading.domain.GradingJob;
import ar.edu.utn.frc.tup.p4.grading.domain.JobAttempts;
import ar.edu.utn.frc.tup.p4.grading.domain.port.GradingProfileCatalog;
import ar.edu.utn.frc.tup.p4.grading.domain.port.PendingGradingJobs;
import ar.edu.utn.frc.tup.p4.grading.domain.profile.ToolSnapshot;
import ar.edu.utn.frc.tup.p4.grading.domain.profile.ToolSnapshotUnreadableException;
import ar.edu.utn.frc.tup.p4.grading.usecase.PipelineTargetResolver;

import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Claims and inserts PENDING rows of grading_job (HU-1.1-T3).
 */
@Component
public final class PendingGradingJobsAdapter implements PendingGradingJobs, GradingJobRegistry {

    /** Spring Data repository of {@code grading_job}. */
    private final GradingJobRepository repository;

    /** Resolves the execution target to use for the job. */
    private final PipelineTargetResolver targetResolver;

    /** Catalog read once at accept to freeze the tool snapshot (HU-12.3-T2). */
    private final GradingProfileCatalog profiles;

    /**
     * Creates the adapter.
     *
     * @param jobs Spring Data repository of {@code grading_job}
     * @param resolver resolver to determine the pipeline target
     * @param catalog catalog read once per accepted job to freeze its tool snapshot
     */
    public PendingGradingJobsAdapter(final GradingJobRepository jobs,
                                     final PipelineTargetResolver resolver,
                                     final GradingProfileCatalog catalog) {
        this.profiles = Objects.requireNonNull(catalog, "catalog");
        this.repository = Objects.requireNonNull(jobs, "jobs");
        this.targetResolver = Objects.requireNonNull(resolver, "resolver");
    }

    // HU-12.3-T2: the profile is read once, in the accept transaction, and frozen in the same insert.
    // A profile missing here (removed between admission and insert) fails the accept: no job without snapshot.
    private GradingJobEntity frozen(final GradingJobEntity job) {
        job.freezeToolSnapshot(ToolSnapshotAtAccept.of(profiles, job.getProfileId()));
        return job;
    }

    @Override
    public List<GradingJob> fetchPending(final int batchSize) {
        return repository.claimPendingOrderedByJobId(batchSize).stream()
                .map(this::toJob)
                .toList();
    }

    @Override
    public Optional<GradingJob> claim(final long jobId, final int observedRetryCount,
                                      final int observedDispatchRetryCount) {
        return repository.claimPendingByJobId(jobId, observedRetryCount, observedDispatchRetryCount)
                .map(this::toJob);
    }

    private GradingJob toJob(final GradingJobRepository.PendingJobRow row) {
        final GradingJob job = GradingJob.pending(row.getJobId(), row.getExecutionId(), new GradingInputs(
                new RepoRef(row.getSourceRepo(), row.getSourceSha()),
                new RepoRef(row.getTestsRepo(), row.getTestsSha()), row.getTestsPath()),
                new JobAttempts(row.getRetryCount(), row.getDispatchRetryCount(),
                        row.getRedispatchCount()), row.getDraftConfig())
                .withCreatedAt(row.getCreatedAt())
                .withProfileId(row.getProfileId())
                .withOrganizationId(row.getOrganizationId())
                .withComponentStacks(ComponentStacksJson.parse(row.getComponentStacks()));
        // The snapshot is not read here: a damaged one must fail its own job where it is used (PendingJobStep),
        // not the listing of the whole batch. A legacy row has none.
        return row.getHasToolSnapshot() ? job.withLazyFrozenTool(() -> loadSnapshot(row.getJobId())) : job;
    }

    private ToolSnapshot loadSnapshot(final long jobId) {
        return repository.findToolSnapshotJson(jobId)
                .map(GradingJobEntity.ToolSnapshotJson::parse)
                .orElseThrow(() -> new ToolSnapshotUnreadableException(
                        "grading_job.tool_snapshot of job " + jobId + " disappeared"));
    }

    @Override
    public void insertPendingJob(final UUID executionId, final String attemptId, final String profileId,
                                 final GradingInputs inputs, final UUID organizationId) {
        final long targetId = targetResolver.targetIdAtCreation(inputs.tests().repo(), inputs.testsPath(),
                organizationId);
        repository.save(frozen(
                GradingJobEntity.pending(executionId, attemptId, profileId, inputs, targetId, organizationId)));
    }

    @Override
    public void insertPendingJob(final UUID executionId, final String attemptId, final String profileId,
                                 final GradingInputs inputs, final String evaluationRef,
                                 final UUID organizationId) {
        final long targetId = targetResolver.targetIdAtCreation(inputs.tests().repo(), inputs.testsPath(),
                organizationId);
        repository.save(frozen(GradingJobEntity.pending(executionId, attemptId, profileId, inputs, targetId,
                evaluationRef, organizationId)));
    }

    @Override
    public void insertPendingJob(final UUID executionId, final String attemptId, final String profileId,
                                 final GradingInputs inputs, final String evaluationRef,
                                 final PublicationIdentity publication, final UUID organizationId) {
        final long targetId = targetResolver.targetIdAtCreation(inputs.tests().repo(), inputs.testsPath(),
                organizationId);
        repository.save(frozen(GradingJobEntity.pending(executionId, attemptId, profileId, inputs, targetId,
                evaluationRef, organizationId).withPublication(publication)));
    }

    @Override
    public void insertPendingJob(final UUID executionId, final String attemptId, final String profileId,
                                 final GradingInputs inputs, final AcceptedJobExtras extras,
                                 final UUID organizationId) {
        final long targetId = targetResolver.targetIdAtCreation(inputs.tests().repo(), inputs.testsPath(),
                organizationId);
        final GradingJobEntity job = GradingJobEntity.pending(executionId, attemptId, profileId, inputs, targetId,
                extras.evaluationRef(), organizationId).withComponentStacks(extras.componentStacks());
        repository.save(frozen(extras.publication() == null ? job : job.withPublication(extras.publication())));
    }

    @Override
    public Optional<UUID> findExecutionIdByAttemptIdAndSourceSha(final String attemptId, final String sourceSha,
                                                                 final String evaluationRef,
                                                                 final UUID organizationId) {
        return repository.findExecutionIdByAttemptIdAndSourceShaAndEvaluationRefAndOrganizationId(attemptId,
                sourceSha, evaluationRef, organizationId);
    }

    @Override
    public Optional<UUID> findExecutionIdByAttemptIdAndSourceSha(final String attemptId, final String sourceSha,
                                                                  final UUID organizationId) {
        return repository.findExecutionIdByAttemptIdAndSourceShaAndOrganizationId(attemptId, sourceSha, organizationId);
    }

    @Override
    public void acquireSourcePairLock(final String attemptId, final String sourceSha, final UUID organizationId) {
        repository.acquireSourcePairLock(organizationId + ":" + attemptId + ':' + sourceSha);
    }
}
