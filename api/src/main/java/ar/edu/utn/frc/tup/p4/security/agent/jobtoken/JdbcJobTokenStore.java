package ar.edu.utn.frc.tup.p4.security.agent.jobtoken;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * JDBC implementation of {@link JobTokenStore}.
 */
public final class JdbcJobTokenStore implements JobTokenStore {

    /** Row mapper. */
    private static final RowMapper<StoredJobToken> MAPPER = (rs, i) -> new StoredJobToken(
            rs.getObject("jti", UUID.class), rs.getLong("job_id"),
            instant(rs, "issued_at"), instant(rs, "expires_at"),
            instant(rs, "used_at"), instant(rs, "revoked_at"));

    /** Database access. */
    private final JdbcTemplate jdbc;

    /**
     * @param jdbcTemplate database access
     */
    public JdbcJobTokenStore(final JdbcTemplate jdbcTemplate) {
        this.jdbc = jdbcTemplate;
    }

    @Override
    public void insert(final StoredJobToken token) {
        jdbc.update("INSERT INTO agent_job_token (jti, job_id, issued_at, expires_at) VALUES (?, ?, ?, ?)",
                token.jti(), token.jobId(), Timestamp.from(token.issuedAt()), Timestamp.from(token.expiresAt()));
    }

    @Override
    public Optional<StoredJobToken> find(final UUID jti) {
        return jdbc.query("SELECT jti, job_id, issued_at, expires_at, used_at, revoked_at "
                + "FROM agent_job_token WHERE jti = ?", MAPPER, jti).stream().findFirst();
    }

    @Override
    public int revokeUnusedFor(final long jobId, final Instant now) {
        return jdbc.update("UPDATE agent_job_token SET revoked_at = ? "
                + "WHERE job_id = ? AND used_at IS NULL AND revoked_at IS NULL", Timestamp.from(now), jobId);
    }

    @Override
    public int revokeAllFor(final long jobId, final Instant now) {
        return jdbc.update("UPDATE agent_job_token SET revoked_at = ? "
                + "WHERE job_id = ? AND revoked_at IS NULL", Timestamp.from(now), jobId);
    }

    @Override
    public List<UUID> findLiveIdsFor(final long jobId) {
        return jdbc.queryForList("SELECT jti FROM agent_job_token WHERE job_id = ? AND revoked_at IS NULL",
                UUID.class, jobId);
    }

    @Override
    public int revokeByIds(final Collection<UUID> jtis, final Instant now) {
        if (jtis.isEmpty()) {
            return 0;
        }
        final String marks = String.join(", ", Collections.nCopies(jtis.size(), "?"));
        final List<Object> args = new ArrayList<>();
        args.add(Timestamp.from(now));
        args.addAll(jtis);
        return jdbc.update("UPDATE agent_job_token SET revoked_at = ? WHERE revoked_at IS NULL AND jti IN ("
                + marks + ")", args.toArray());
    }

    @Override
    public boolean markUsed(final UUID jti, final Instant now) {
        final Timestamp ts = Timestamp.from(now);
        return jdbc.update("UPDATE agent_job_token SET used_at = ? "
                + "WHERE jti = ? AND used_at IS NULL AND revoked_at IS NULL AND expires_at > ?",
                ts, jti, ts) == 1;
    }

    @Override
    public int purgeExpired(final Instant before) {
        return jdbc.update("DELETE FROM agent_job_token WHERE expires_at < ?", Timestamp.from(before));
    }

    private static Instant instant(final ResultSet rs, final String column) throws SQLException {
        final Timestamp ts = rs.getTimestamp(column);
        return ts == null ? null : ts.toInstant();
    }
}
