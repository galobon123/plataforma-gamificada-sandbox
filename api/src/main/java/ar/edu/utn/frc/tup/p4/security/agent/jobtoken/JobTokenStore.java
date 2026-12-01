package ar.edu.utn.frc.tup.p4.security.agent.jobtoken;

import ar.edu.utn.frc.tup.p4.shared.security.JobTokenUsage;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Registry of issued per-job tokens.
 */
public interface JobTokenStore extends JobTokenUsage {

    /**
     * @param token row to register
     */
    void insert(StoredJobToken token);

    /**
     * @param jti token id
     * @return the row, if any
     */
    Optional<StoredJobToken> find(UUID jti);

    /**
     * @param jobId job
     * @param now revocation instant
     * @return rows revoked
     */
    int revokeUnusedFor(long jobId, Instant now);

    /**
     * @param jobId job
     * @param now revocation instant
     * @return rows revoked
     */
    int revokeAllFor(long jobId, Instant now);

    /**
     * @param jobId job
     * @return ids of the tokens of the job that are not revoked yet, used or not
     */
    List<UUID> findLiveIdsFor(long jobId);

    /**
     * Revokes only the given tokens, so a token issued meanwhile for the same job stays valid.
     *
     * @param jtis token ids
     * @param now revocation instant
     * @return rows revoked (the ones not revoked before)
     */
    int revokeByIds(Collection<UUID> jtis, Instant now);

    /**
     * @param jti token id
     * @param now consumption instant
     * @return true only if this call consumed the token
     */
    @Override
    boolean markUsed(UUID jti, Instant now);

    /**
     * @param before rows expired before this instant are deleted
     * @return rows deleted
     */
    int purgeExpired(Instant before);
}
