package ar.edu.utn.frc.tup.p4.security.agent.jobtoken;

import java.util.Optional;

/**
 * Tells which CI run identity a per-job token authenticates as. The default
 * resolver knows none, so the identity falls back to the job itself.
 */
public interface AgentRunIdentityResolver {

    /**
     * @param jobId the job the token is bound to
     * @return the run id to use as identity, or empty to use the fallback
     */
    Optional<String> runIdFor(long jobId);
}
