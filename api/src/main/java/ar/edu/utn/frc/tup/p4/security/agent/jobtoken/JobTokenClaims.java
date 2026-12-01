package ar.edu.utn.frc.tup.p4.security.agent.jobtoken;

import java.time.Instant;
import java.util.UUID;

/**
 * Variable claims of a per-job token.
 *
 * @param jti unique token id
 * @param jobId job the token is bound to
 * @param issuedAt iat and nbf
 * @param expiresAt exp
 */
public record JobTokenClaims(UUID jti, long jobId, Instant issuedAt, Instant expiresAt) {
}
