package ar.edu.utn.frc.tup.p4.security.agent.jobtoken;

import java.time.Instant;
import java.util.UUID;

/**
 * @param jti token id
 * @param jobId job the token is bound to
 * @param issuedAt issue instant
 * @param expiresAt expiry instant
 * @param usedAt consumption instant or null
 * @param revokedAt revocation instant or null
 */
public record StoredJobToken(UUID jti, long jobId, Instant issuedAt, Instant expiresAt,
                             Instant usedAt, Instant revokedAt) {
}
