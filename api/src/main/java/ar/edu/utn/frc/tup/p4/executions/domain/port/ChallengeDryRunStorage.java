package ar.edu.utn.frc.tup.p4.executions.domain.port;

import ar.edu.utn.frc.tup.p4.executions.domain.ChallengeRef;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/**
 * Port for challenge coordination and dry-run job counts (HU-9.4-T1).
 */
public interface ChallengeDryRunStorage {


    /** Acquires the challenge lock inside the owning organization.
     * @param challenge challenge reference
     * @param organizationId owning organization
     */
    void acquireChallengeLock(ChallengeRef challenge, UUID organizationId);


    /** Counts active dry-runs inside the organization.
     * @param challenge challenge reference
     * @param organizationId owning organization
     * @return number of active dry-runs
     */
    long countInFlight(ChallengeRef challenge, UUID organizationId);


    /** Counts recent dry-runs inside the organization.
     * @param challenge challenge reference
     * @param windowStart beginning of the sliding window
     * @param organizationId owning organization
     * @return number of recent dry-runs
     */
    long countInWindow(ChallengeRef challenge, Instant windowStart, UUID organizationId);


    /** Finds the oldest recent dry-run inside the organization.
     * @param challenge challenge reference
     * @param windowStart beginning of the sliding window
     * @param organizationId owning organization
     * @return oldest creation time when any recent dry-run exists
     */
    Optional<Instant> findOldestInWindow(ChallengeRef challenge, Instant windowStart, UUID organizationId);
}
