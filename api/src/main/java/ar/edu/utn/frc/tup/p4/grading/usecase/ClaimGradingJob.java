package ar.edu.utn.frc.tup.p4.grading.usecase;

import ar.edu.utn.frc.tup.p4.grading.domain.JobAlreadyClaimedException;
import ar.edu.utn.frc.tup.p4.grading.domain.JobClaim;
import ar.edu.utn.frc.tup.p4.grading.domain.composition.ClaimDecision;
import ar.edu.utn.frc.tup.p4.grading.domain.composition.ManifestVersionGate;
import ar.edu.utn.frc.tup.p4.grading.domain.composition.ManifestVersionRefusedException;
import ar.edu.utn.frc.tup.p4.grading.domain.manifest.GradingJobNotFoundException;
import ar.edu.utn.frc.tup.p4.grading.domain.manifest.GradingManifest;
import ar.edu.utn.frc.tup.p4.grading.domain.port.GradingJobClaims;
import ar.edu.utn.frc.tup.p4.shared.security.JobTokenAlreadyUsedException;
import ar.edu.utn.frc.tup.p4.shared.security.JobTokenUsage;

import java.time.Clock;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * Serves the manifest of a grading job to an agent run and claims the job for
 * that run (HU-3.1-T2).
 *
 * <p>The state is read first (HU-3.1-T4): a missing job is not found,
 * {@code PENDING} is not ready (retryable), a terminal or unknown state is not
 * servable (final) and a job running for another run is already claimed; none
 * of them builds the manifest. A job running for the same run is served at
 * once: the manifest is built with no write and no re-read, so a replay is
 * idempotent. Only a {@code DISPATCHED} job builds the manifest first (a job
 * that cannot be graded is never claimed) and then goes through a single
 * guarded statement that stays the source of truth. There is no outer
 * transaction, so the loser of a race sees the winner on one re-read, which
 * applies the same rule ({@code DISPATCHED} again is retryable). The winner is
 * decided by run id only.</p>
 */
public class ClaimGradingJob {

    /** Builds the manifest. */
    private final BuildGradingManifest build;

    /** Claims and re-reads jobs. */
    private final GradingJobClaims claims;

    /** Source of the claim instant. */
    private final Clock clock;

    /** Optional token store; absent for OIDC identities without per-job tokens. */
    private final JobTokenUsage tokenUsage;

    /** Whether this deployment grades manifest v2 (composition); off by default. */
    private final boolean compositionEnabled;

    /** Whether this deployment grades manifest v3 (per-component composition); off by default. */
    private final boolean perComponentEnabled;

    /**
     * @param manifestBuilder builds the manifest of a job
     * @param jobClaims       claims jobs and reads who holds them
     * @param timeSource      source of the claim instant
     */
    public ClaimGradingJob(final BuildGradingManifest manifestBuilder, final GradingJobClaims jobClaims,
                           final Clock timeSource) {
        this(manifestBuilder, jobClaims, timeSource, null);
    }

    /**
     * @param manifestBuilder builds the manifest of a job
     * @param jobClaims claims jobs and reads who holds them
     * @param timeSource source of the claim instant
     * @param usage optional atomic consumer for per-job tokens
     */
    public ClaimGradingJob(final BuildGradingManifest manifestBuilder, final GradingJobClaims jobClaims,
                           final Clock timeSource, final JobTokenUsage usage) {
        this(manifestBuilder, jobClaims, timeSource, usage, false);
    }

    /**
     * @param manifestBuilder builds the manifest of a job
     * @param jobClaims claims jobs and reads who holds them
     * @param timeSource source of the claim instant
     * @param usage optional atomic consumer for per-job tokens
     * @param compositionGraded whether this deployment grades manifest v2; a v2 manifest is refused otherwise
     */
    public ClaimGradingJob(final BuildGradingManifest manifestBuilder, final GradingJobClaims jobClaims,
                           final Clock timeSource, final JobTokenUsage usage, final boolean compositionGraded) {
        this(manifestBuilder, jobClaims, timeSource, usage, compositionGraded, false);
    }

    /**
     * @param manifestBuilder builds the manifest of a job
     * @param jobClaims claims jobs and reads who holds them
     * @param timeSource source of the claim instant
     * @param usage optional atomic consumer for per-job tokens
     * @param compositionGraded whether this deployment grades manifest v2; a v2 manifest is refused otherwise
     * @param perComponentGraded whether this deployment grades manifest v3; a v3 manifest is refused otherwise
     */
    public ClaimGradingJob(final BuildGradingManifest manifestBuilder, final GradingJobClaims jobClaims,
                           final Clock timeSource, final JobTokenUsage usage, final boolean compositionGraded,
                           final boolean perComponentGraded) {
        this.compositionEnabled = compositionGraded;
        this.perComponentEnabled = perComponentGraded;
        this.build = Objects.requireNonNull(manifestBuilder, "manifestBuilder");
        this.claims = Objects.requireNonNull(jobClaims, "jobClaims");
        this.clock = Objects.requireNonNull(timeSource, "timeSource");
        this.tokenUsage = usage;
    }

    /**
     * Builds the manifest and claims the job for the run.
     *
     * @param jobId      {@code grading_job.job_id}
     * @param runId      the claiming run id
     * @param runAttempt the claiming run attempt
     * @return the manifest of the job
     * @throws GradingJobNotFoundException  when no job has that id
     * @throws ar.edu.utn.frc.tup.p4.grading.domain.manifest.ManifestUnavailableException when the job
     *         exists but cannot be graded
     * @throws ar.edu.utn.frc.tup.p4.grading.domain.JobAlreadyClaimedException when another run holds the job
     * @throws ar.edu.utn.frc.tup.p4.grading.domain.JobNotReadyException when the job is pending or dispatched and unclaimed
     * @throws ar.edu.utn.frc.tup.p4.grading.domain.JobNotServableException when the job ended or is in an unknown state
     */
    public GradingManifest claim(final long jobId, final String runId, final int runAttempt) {
        return claim(jobId, runId, runAttempt, null);
    }

    /**
     * Claims a job and consumes the supplied per-job token in the same transaction.
     * The token is consumed only after the job and manifest checks succeed, so
     * retryable state conflicts leave it available.
     *
     * @param jobId grading job identifier
     * @param runId claiming run identifier
     * @param runAttempt claiming run attempt
     * @param tokenId optional authenticated per-job token identifier
     * @return the job manifest
     */
    public GradingManifest claim(final long jobId, final String runId, final int runAttempt, final String tokenId) {
        return claim(jobId, runId, runAttempt, tokenId, Set.of());
    }

    /**
     * Same as the claim above, with the manifest versions the agent announced. A manifest whose version the agent
     * did not announce, or this deployment does not grade, is refused before the job is claimed and before the
     * token is consumed, so the job stays available to a capable agent.
     *
     * @param jobId grading job identifier
     * @param runId claiming run identifier
     * @param runAttempt claiming run attempt
     * @param tokenId optional authenticated per-job token identifier
     * @param agentVersions manifest versions the agent announced beyond 1, empty when it announced none
     * @return the job manifest
     * @throws ManifestVersionRefusedException when the manifest version cannot be taken
     */
    public GradingManifest claim(final long jobId, final String runId, final int runAttempt, final String tokenId,
                                 final Set<Integer> agentVersions) {
        return claims.inTransaction(() -> {
            final GradingManifest manifest = claimManifest(jobId, runId, runAttempt, agentVersions);
            consumeToken(tokenId);
            return manifest;
        });
    }

    private GradingManifest claimManifest(final long jobId, final String runId, final int runAttempt,
                                          final Set<Integer> agentVersions) {
        final JobClaim pre = read(jobId);
        if (!pre.isDispatched()) {
            pre.requireRunningFor(jobId, runId);
            return negotiated(build.build(jobId), agentVersions);
        }
        if (!pre.isDispatchedFor(runId)) {
            throw new JobAlreadyClaimedException(jobId);
        }
        final GradingManifest manifest = negotiated(build.build(jobId), agentVersions);
        if (claims.claimDispatched(jobId, runId, runAttempt, clock.instant(), manifest.runBudgetSeconds())) {
            return manifest;
        }
        read(jobId).requireRunningFor(jobId, runId);
        return manifest;
    }

    // Fail closed: the manifest version is the job's own, and the agent must have announced it.
    private GradingManifest negotiated(final GradingManifest manifest, final Set<Integer> agentVersions) {
        final ClaimDecision decision =
                ManifestVersionGate.decide(manifest.schemaVersion(), agentVersions, compositionEnabled,
                        perComponentEnabled);
        if (decision != ClaimDecision.CLAIM) {
            throw new ManifestVersionRefusedException(decision);
        }
        return manifest;
    }

    private void consumeToken(final String tokenId) {
        if (tokenId != null && (tokenUsage == null
                || !tokenUsage.markUsed(UUID.fromString(tokenId), clock.instant()))) {
            throw new JobTokenAlreadyUsedException("Job token was already used");
        }
    }

    private JobClaim read(final long jobId) {
        return claims.currentClaim(jobId).orElseThrow(() -> new GradingJobNotFoundException(jobId));
    }
}
