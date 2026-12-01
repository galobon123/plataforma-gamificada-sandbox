package ar.edu.utn.frc.tup.p4.grading.adapter.persistence;

import ar.edu.utn.frc.tup.p4.executions.domain.ChallengeRef;
import ar.edu.utn.frc.tup.p4.executions.domain.GradingJobState;
import ar.edu.utn.frc.tup.p4.executions.domain.port.ChallengeDryRunStorage;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Persistence adapter for challenge locking and dry-run counts (HU-9.4-T1).
 */
@Component
public final class DryRunChallengeLimitAdapter implements ChallengeDryRunStorage {

    /** In-flight grading job states. */
    private static final Collection<String> IN_FLIGHT_STATES = List.of(
            GradingJobState.PENDING.name(),
            GradingJobState.DISPATCHED.name(),
            GradingJobState.RUNNING.name());

    /** Parameter name for challenge. */
    private static final String CHALLENGE_PARAM = "challenge";

    /** Parameter name for window start. */
    private static final String WINDOW_START_PARAM = "windowStart";

    /** Spring Data repository for {@code grading_job}. */
    private final GradingJobRepository repository;

    /**
     * @param gradingJobRepository repository for grading job table
     */
    public DryRunChallengeLimitAdapter(final GradingJobRepository gradingJobRepository) {
        this.repository = Objects.requireNonNull(gradingJobRepository, "gradingJobRepository");
    }

    @Override
    public void acquireChallengeLock(final ChallengeRef challenge, final UUID organizationId) {
        Objects.requireNonNull(challenge, CHALLENGE_PARAM);
        repository.acquireChallengeLock(organizationId + ":" + challenge.canonicalKey());
    }

    @Override
    public long countInFlight(final ChallengeRef challenge, final UUID organizationId) {
        Objects.requireNonNull(challenge, CHALLENGE_PARAM);
        return repository.countOrganizationInFlightDryRuns(organizationId, challenge.testsRepo(),
                challenge.testsPath(), IN_FLIGHT_STATES);
    }

    @Override
    public long countInWindow(final ChallengeRef challenge, final Instant windowStart, final UUID organizationId) {
        Objects.requireNonNull(challenge, CHALLENGE_PARAM);
        Objects.requireNonNull(windowStart, WINDOW_START_PARAM);
        return repository.countOrganizationDryRunsInWindow(organizationId, challenge.testsRepo(),
                challenge.testsPath(), windowStart);
    }

    @Override
    public Optional<Instant> findOldestInWindow(final ChallengeRef challenge, final Instant windowStart,
                                                final UUID organizationId) {
        Objects.requireNonNull(challenge, CHALLENGE_PARAM);
        Objects.requireNonNull(windowStart, WINDOW_START_PARAM);
        return repository.findOldestOrganizationDryRunCreatedAtInWindow(organizationId, challenge.testsRepo(),
                challenge.testsPath(), windowStart);
    }
}
