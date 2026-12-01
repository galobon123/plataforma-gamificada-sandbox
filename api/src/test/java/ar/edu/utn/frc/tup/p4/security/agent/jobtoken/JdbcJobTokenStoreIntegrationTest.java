package ar.edu.utn.frc.tup.p4.security.agent.jobtoken;

import ar.edu.utn.frc.tup.p4.AbstractPostgresMigrationTest;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.List;

import static ar.edu.utn.frc.tup.p4.security.agent.jobtoken.JobTokenTestSupport.NOW;
import static ar.edu.utn.frc.tup.p4.security.agent.jobtoken.JobTokenTestSupport.fixedClock;
import static ar.edu.utn.frc.tup.p4.security.agent.jobtoken.JobTokenTestSupport.properties;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Exercises the JDBC store and the issuer against a real Postgres.
 */
class JdbcJobTokenStoreIntegrationTest extends AbstractPostgresMigrationTest {

    private static DriverManagerDataSource dataSource;
    private static JdbcTemplate jdbc;
    private static JdbcJobTokenStore store;

    @BeforeAll
    static void init() {
        dataSource = new DriverManagerDataSource(
                postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
        jdbc = new JdbcTemplate(dataSource);
        store = new JdbcJobTokenStore(jdbc);
    }

    @BeforeEach
    void clean() {
        jdbc.update("DELETE FROM agent_job_token");
    }

    private static UUID insert(final long jobId, final Instant expiresAt) {
        final UUID jti = UUID.randomUUID();
        store.insert(new StoredJobToken(jti, jobId, expiresAt.minusSeconds(900), expiresAt, null, null));
        return jti;
    }

    @Test
    void insertsAndFindsATokenWithNullUsedAndRevokedAt() {
        final UUID jti = insert(1L, NOW.plusSeconds(900));

        final StoredJobToken found = store.find(jti).orElseThrow();
        assertThat(found.jobId()).isEqualTo(1L);
        assertThat(found.expiresAt()).isEqualTo(NOW.plusSeconds(900));
        assertThat(found.issuedAt()).isEqualTo(NOW);
        assertThat(found.usedAt()).isNull();
        assertThat(found.revokedAt()).isNull();
        assertThat(store.find(UUID.randomUUID())).isEmpty();
    }

    @Test
    void markUsedReturnsTrueOnlyOnceWhenTwoThreadsRace() throws Exception {
        final UUID jti = insert(1L, NOW.plusSeconds(900));
        final CountDownLatch start = new CountDownLatch(1);
        final ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            final Callable<Boolean> attempt = () -> {
                start.await();
                return store.markUsed(jti, NOW);
            };
            final Future<Boolean> first = pool.submit(attempt);
            final Future<Boolean> second = pool.submit(attempt);
            start.countDown();

            assertThat(List.of(first.get(), second.get())).containsExactlyInAnyOrder(true, false);
        } finally {
            pool.shutdownNow();
        }
        assertThat(store.find(jti).orElseThrow().usedAt()).isEqualTo(NOW);
    }

    @Test
    void markUsedReturnsFalseOnARevokedToken() {
        final UUID jti = insert(1L, NOW.plusSeconds(900));
        store.revokeUnusedFor(1L, NOW);

        assertThat(store.markUsed(jti, NOW)).isFalse();
    }

    @Test
    void markUsedReturnsFalseOnAnExpiredToken() {
        final UUID jti = insert(1L, NOW.plusSeconds(10));

        assertThat(store.markUsed(jti, NOW.plusSeconds(10))).isFalse();
        assertThat(store.markUsed(jti, NOW.plusSeconds(11))).isFalse();
    }

    @Test
    void markUsedReturnsFalseOnAnUnknownToken() {
        assertThat(store.markUsed(UUID.randomUUID(), NOW)).isFalse();
    }

    @Test
    void revokeUnusedForDoesNotTouchUsedTokensOrOtherJobs() {
        final UUID unused = insert(1L, NOW.plusSeconds(900));
        final UUID used = insert(1L, NOW.plusSeconds(900));
        final UUID other = insert(2L, NOW.plusSeconds(900));
        store.markUsed(used, NOW);

        assertThat(store.revokeUnusedFor(1L, NOW)).isEqualTo(1);

        assertThat(store.find(unused).orElseThrow().revokedAt()).isEqualTo(NOW);
        assertThat(store.find(used).orElseThrow().revokedAt()).isNull();
        assertThat(store.find(other).orElseThrow().revokedAt()).isNull();
    }

    @Test
    void revokeAllForAlsoRevokesUsedTokensButNotAlreadyRevokedOnes() {
        final UUID used = insert(1L, NOW.plusSeconds(900));
        final UUID revoked = insert(1L, NOW.plusSeconds(900));
        store.markUsed(used, NOW);
        store.revokeUnusedFor(1L, NOW.minusSeconds(5));
        final UUID fresh = insert(1L, NOW.plusSeconds(900));

        store.revokeAllFor(1L, NOW);

        assertThat(store.find(used).orElseThrow().revokedAt()).isEqualTo(NOW);
        assertThat(store.find(fresh).orElseThrow().revokedAt()).isEqualTo(NOW);
        assertThat(store.find(revoked).orElseThrow().revokedAt()).isEqualTo(NOW.minusSeconds(5));
    }

    @Test
    void purgeExpiredHonoursTheGracePeriod() {
        final UUID longGone = insert(1L, NOW.minusSeconds(100_000));
        final UUID withinGrace = insert(1L, NOW.minusSeconds(100));
        final UUID alive = insert(1L, NOW.plusSeconds(900));

        final int deleted = store.purgeExpired(NOW.minusSeconds(86_400));

        assertThat(deleted).isEqualTo(1);
        assertThat(store.find(longGone)).isEmpty();
        assertThat(store.find(withinGrace)).isPresent();
        assertThat(store.find(alive)).isPresent();
    }

    @Test
    void twoIssuesOfTheSameJobLeaveExactlyOneLiveToken() {
        final JobTokenIssuer issuer = new JobTokenIssuer(
                new JobTokenCodec(properties(), new ObjectMapper(), fixedClock()), store,
                new TransactionTemplate(new DataSourceTransactionManager(dataSource)), properties(), fixedClock());

        final IssuedJobToken first = issuer.issue(5L);
        final IssuedJobToken second = issuer.issue(5L);

        final List<String> live = jdbc.queryForList("SELECT jti::text FROM agent_job_token "
                + "WHERE job_id = 5 AND used_at IS NULL AND revoked_at IS NULL", String.class);
        assertThat(live).containsExactly(second.tokenId());
        assertThat(store.find(UUID.fromString(first.tokenId())).orElseThrow().revokedAt()).isEqualTo(NOW);
    }

    @Test
    void revokeByIdsLeavesAnotherTokenOfTheSameJobAlive() {
        final UUID old = insert(1L, NOW.plusSeconds(900));
        final UUID alreadyRevoked = insert(1L, NOW.plusSeconds(900));
        store.revokeByIds(List.of(alreadyRevoked), NOW.minusSeconds(5));
        final UUID fresh = insert(1L, NOW.plusSeconds(900));

        final int revoked = store.revokeByIds(List.of(old, alreadyRevoked), NOW);

        assertThat(revoked).isEqualTo(1);
        assertThat(store.find(old).orElseThrow().revokedAt()).isEqualTo(NOW);
        assertThat(store.find(alreadyRevoked).orElseThrow().revokedAt()).isEqualTo(NOW.minusSeconds(5));
        assertThat(store.find(fresh).orElseThrow().revokedAt()).isNull();
    }

    @Test
    void revokeByIdsWithNoIdsRevokesNothing() {
        final UUID live = insert(1L, NOW.plusSeconds(900));

        assertThat(store.revokeByIds(List.of(), NOW)).isZero();
        assertThat(store.find(live).orElseThrow().revokedAt()).isNull();
    }

    @Test
    void findLiveIdsForListsOnlyTheUnrevokedTokensOfThatJob() {
        final UUID live = insert(1L, NOW.plusSeconds(900));
        final UUID revoked = insert(1L, NOW.plusSeconds(900));
        store.revokeByIds(List.of(revoked), NOW);
        insert(2L, NOW.plusSeconds(900));

        assertThat(store.findLiveIdsFor(1L)).containsExactly(live);
    }
}
