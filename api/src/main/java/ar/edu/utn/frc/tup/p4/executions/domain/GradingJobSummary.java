package ar.edu.utn.frc.tup.p4.executions.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * Lightweight read model; excludes source archives, config and complete agent output.
 * @param executionId public identifier
 * @param state persisted coordinator state
 * @param agentStatus only the status scalar from the agent result
 * @param scoreEarned persisted earned points
 * @param scoreMax persisted available points
 * @param createdAt enqueue timestamp
 * @param completedAt completion timestamp, when recorded
 * @param sourceSha evaluated commit
 * @param profileId execution profile
 */
public record GradingJobSummary(UUID executionId, String state, String agentStatus,
                                BigDecimal scoreEarned, BigDecimal scoreMax,
                                Instant createdAt, Instant completedAt, String sourceSha, String profileId) {
}
