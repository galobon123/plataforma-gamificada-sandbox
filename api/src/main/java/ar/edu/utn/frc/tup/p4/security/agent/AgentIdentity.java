package ar.edu.utn.frc.tup.p4.security.agent;

import java.util.Objects;

/**
 * Identity of the CI run that is calling the module: the module claims a job
 * for exactly this run (HU-3.1-T2) and accepts a result only from it (HU-2.1-T3).
 *
 * @param runId the workflow run identifier ({@code run_id} claim)
 * @param runAttempt the attempt number of that run ({@code run_attempt} claim)
 * @param tokenId the {@code jti} of a per-job token, null for an Actions token
 */
public record AgentIdentity(String runId, int runAttempt, String tokenId) {

    /** First attempt number GitHub assigns to a run. */
    public static final int FIRST_ATTEMPT = 1;

    /**
     * Identity that carries no per-job token.
     *
     * @param run the workflow run identifier
     * @param attempt the attempt number of that run
     */
    public AgentIdentity(final String run, final int attempt) {
        this(run, attempt, null);
    }

    /**
     * Compact constructor validating the identity.
     */
    public AgentIdentity {
        Objects.requireNonNull(runId, "runId must not be null");
        if (runId.isBlank()) {
            throw new IllegalArgumentException("runId must not be blank");
        }
        if (runAttempt < FIRST_ATTEMPT) {
            throw new IllegalArgumentException("runAttempt must be positive");
        }
    }
}
