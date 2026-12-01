package ar.edu.utn.frc.tup.p4.security.agent;

/**
 * What an agent request asks for, as far as authentication needs to know.
 *
 * @param jobId the {@code {id}} of the route, or null if none
 * @param claimRoute true for the call that claims the job
 */
public record AgentCall(Long jobId, boolean claimRoute) {
}
