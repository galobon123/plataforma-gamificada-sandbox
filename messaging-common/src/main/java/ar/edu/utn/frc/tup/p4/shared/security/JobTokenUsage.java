package ar.edu.utn.frc.tup.p4.shared.security;

import java.time.Instant;
import java.util.UUID;

/**
 * Atomic consumption operation for an optional per-job agent token.
 *
 * <p>The API module uses this small boundary from the transactional claim
 * flow without coupling the grading use case to the authentication adapter.
 * Implementations must return {@code true} only for the request that changed
 * the token from unused to used.</p>
 */
public interface JobTokenUsage {

    /**
     * Marks a live, unrevoked token as consumed.
     *
     * @param jti token identifier
     * @param now consumption instant
     * @return {@code true} only when this call consumed the token
     */
    boolean markUsed(UUID jti, Instant now);
}
