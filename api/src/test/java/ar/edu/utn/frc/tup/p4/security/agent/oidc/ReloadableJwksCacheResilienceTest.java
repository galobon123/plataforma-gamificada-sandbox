package ar.edu.utn.frc.tup.p4.security.agent.oidc;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.NoSuchAlgorithmException;
import java.security.PublicKey;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * What the cache does when the remote JWKS is hostile or unreachable: a flood of tokens
 * with unknown {@code kid} must not become a flood of fetches, and the last good keys
 * must survive a bad answer.
 */
@Timeout(value = 30, unit = TimeUnit.SECONDS)
class ReloadableJwksCacheResilienceTest {

    private static final int FLOOD = 48;
    private static final Duration COOLDOWN = Duration.ofSeconds(10);
    private static final Duration BACKOFF = Duration.ofSeconds(1);
    private static final Duration TTL = Duration.ofMinutes(15);
    private static final Duration LOCK_TIMEOUT = Duration.ofSeconds(2);

    private PublicKey key1;
    private PublicKey key2;

    @BeforeEach
    void setUp() throws NoSuchAlgorithmException {
        final KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        key1 = generator.generateKeyPair().getPublic();
        key2 = generator.generateKeyPair().getPublic();
    }

    @Test
    void floodOfUnknownKids_afterAGoodFetch_costsExactlyOneFetch() throws Exception {
        final AtomicInteger fetches = new AtomicInteger();
        final ReloadableJwksCache cache = cache(() -> {
            fetches.incrementAndGet();
            return Map.of("kid-1", key1);
        }, new MutableClock());

        final List<Throwable> outcomes = flood(cache);

        assertThat(fetches).hasValue(1);
        assertThat(outcomes).hasSize(FLOOD).allSatisfy(outcome -> assertThat(outcome)
                .isInstanceOf(UnknownKeyIdException.class));
    }

    @Test
    void floodOfUnknownKids_duringAnOutage_costsExactlyOneFetch() throws Exception {
        final AtomicInteger fetches = new AtomicInteger();
        final ReloadableJwksCache cache = cache(() -> {
            fetches.incrementAndGet();
            throw new IllegalStateException("GitHub is down");
        }, new MutableClock());

        final List<Throwable> outcomes = flood(cache);

        assertThat(fetches).hasValue(1);
        assertThat(outcomes).hasSize(FLOOD).allSatisfy(outcome -> assertThat(outcome)
                .isInstanceOf(JwksUnavailableException.class));
    }

    @Test
    void floodOfUnknownKids_whenTheAnswerIsAnEmptyOrNullSet_costsOneFetchPerBackoffWindow() {
        final AtomicInteger fetches = new AtomicInteger();
        final AtomicReference<Map<String, PublicKey>> answer = new AtomicReference<>(Map.of());
        final MutableClock clock = new MutableClock();
        final ReloadableJwksCache cache = cache(() -> {
            fetches.incrementAndGet();
            return answer.get();
        }, clock);

        for (int i = 0; i < FLOOD; i++) {
            final String kid = "garbage-" + i;
            assertThatThrownBy(() -> cache.getKey(kid))
                    .isInstanceOfAny(UnknownKeyIdException.class, JwksUnavailableException.class);
        }
        assertThat(fetches).hasValue(1);

        answer.set(null);
        clock.advance(BACKOFF.plusMillis(1));
        assertThatThrownBy(() -> cache.getKey("garbage-next"))
                .isInstanceOfAny(UnknownKeyIdException.class, JwksUnavailableException.class);
        assertThat(fetches).hasValue(2);
    }

    @Test
    void afterTheTtl_aSetWithoutTheKidRevokesIt() {
        final MutableClock clock = new MutableClock();
        final AtomicReference<Map<String, PublicKey>> remote = new AtomicReference<>(Map.of("kid-1", key1));
        final ReloadableJwksCache cache = cache(remote::get, clock);
        assertThat(cache.getKey("kid-1")).isEqualTo(key1);

        remote.set(Map.of("kid-2", key2));
        clock.advance(TTL.plusSeconds(1));

        assertThatThrownBy(() -> cache.getKey("kid-1")).isInstanceOf(UnknownKeyIdException.class);
        assertThat(cache.getKey("kid-2")).isEqualTo(key2);
    }

    @Test
    void afterTheTtl_anEmptyAnswerKeepsTheLastGoodKeyAndDoesNotRefetchWithinTheBackoff() {
        final MutableClock clock = new MutableClock();
        final AtomicInteger fetches = new AtomicInteger();
        final AtomicReference<Map<String, PublicKey>> remote = new AtomicReference<>(Map.of("kid-1", key1));
        final ReloadableJwksCache cache = cache(() -> {
            fetches.incrementAndGet();
            return remote.get();
        }, clock);
        assertThat(cache.getKey("kid-1")).isEqualTo(key1);
        assertThat(fetches).hasValue(1);

        remote.set(Map.of());
        clock.advance(TTL.plusSeconds(1));

        assertThat(cache.getKey("kid-1")).isEqualTo(key1);
        assertThat(cache.getKey("kid-1")).isEqualTo(key1);
        assertThat(fetches).hasValue(2);
    }

    @Test
    void whileAnotherThreadReloads_aThreadWithAStaleKeyKeepsServingIt() throws Exception {
        final MutableClock clock = new MutableClock();
        final CountDownLatch reloading = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);
        final AtomicInteger fetches = new AtomicInteger();
        final ReloadableJwksCache cache = new ReloadableJwksCache(() -> {
            if (fetches.incrementAndGet() > 1) {
                reloading.countDown();
                await(release);
            }
            return Map.of("kid-1", key1);
        }, COOLDOWN, BACKOFF, Duration.ofMillis(100), TTL, Map.of(), clock);
        assertThat(cache.getKey("kid-1")).isEqualTo(key1);
        clock.advance(TTL.plusSeconds(1));

        final CompletableFuture<PublicKey> reloader = CompletableFuture.supplyAsync(() -> cache.getKey("kid-1"));
        try {
            assertThat(reloading.await(5, TimeUnit.SECONDS)).isTrue();

            assertThat(cache.getKey("kid-1")).isEqualTo(key1);
        } finally {
            release.countDown();
            assertThat(reloader.get(5, TimeUnit.SECONDS)).isEqualTo(key1);
        }
        assertThat(fetches).hasValue(2);
    }

    @Test
    void aThreadInterruptedWhileWaitingForTheReloadLockGivesUpAndKeepsItsInterruptFlag() throws Exception {
        final CountDownLatch reloading = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);
        final ReloadableJwksCache cache = new ReloadableJwksCache(() -> {
            reloading.countDown();
            await(release);
            return Map.of("kid-1", key1);
        }, COOLDOWN, BACKOFF, Duration.ofSeconds(20), TTL, Map.of(), new MutableClock());
        final CompletableFuture<PublicKey> reloader = CompletableFuture.supplyAsync(() -> cache.getKey("kid-1"));
        assertThat(reloading.await(5, TimeUnit.SECONDS)).isTrue();

        final AtomicReference<Throwable> failure = new AtomicReference<>();
        final AtomicBoolean flagKept = new AtomicBoolean();
        final Thread waiter = new Thread(() -> {
            try {
                cache.getKey("kid-2");
            } catch (final RuntimeException ex) {
                failure.set(ex);
                flagKept.set(Thread.currentThread().isInterrupted());
            }
        });
        try {
            waiter.start();
            waiter.interrupt();
            waiter.join(5_000);

            assertThat(waiter.isAlive()).isFalse();
            assertThat(failure.get()).isInstanceOf(JwksUnavailableException.class)
                    .hasMessageContaining("Interrupted while waiting");
            assertThat(flagKept).isTrue();
        } finally {
            release.countDown();
            reloader.get(5, TimeUnit.SECONDS);
        }
    }

    @Test
    void aHostileKidCannotForgeLogLinesNorBloatTheMessages() {
        final String hostile = "x\r\nERROR forged line\t" + "y".repeat(500);

        assertThatThrownBy(() -> cache(() -> {
            throw new IllegalStateException("down");
        }, new MutableClock()).getKey(hostile)).isInstanceOf(JwksUnavailableException.class)
                .satisfies(ReloadableJwksCacheResilienceTest::assertSafeMessage);
        assertThatThrownBy(() -> cache(() -> Map.of("kid-1", key1), new MutableClock()).getKey(hostile))
                .isInstanceOf(UnknownKeyIdException.class)
                .satisfies(ReloadableJwksCacheResilienceTest::assertSafeMessage);
    }

    private static void assertSafeMessage(final Throwable failure) {
        assertThat(failure.getMessage()).doesNotContain("\r", "\n", "\t").hasSizeLessThan(200);
    }

    private ReloadableJwksCache cache(final JwksFetcher fetcher, final Clock clock) {
        return new ReloadableJwksCache(fetcher, COOLDOWN, BACKOFF, LOCK_TIMEOUT, TTL, Map.of(), clock);
    }

    // FLOOD threads released together, each asking for a kid nobody published.
    private List<Throwable> flood(final ReloadableJwksCache cache) throws Exception {
        final ExecutorService pool = Executors.newFixedThreadPool(FLOOD);
        try {
            final CountDownLatch start = new CountDownLatch(1);
            final List<Future<Throwable>> pending = new ArrayList<>();
            for (int i = 0; i < FLOOD; i++) {
                final String kid = "unknown-" + i;
                pending.add(pool.submit(() -> {
                    await(start);
                    try {
                        cache.getKey(kid);
                        return null;
                    } catch (final RuntimeException ex) {
                        return ex;
                    }
                }));
            }
            start.countDown();
            final List<Throwable> outcomes = new ArrayList<>();
            for (final Future<Throwable> one : pending) {
                outcomes.add(one.get(10, TimeUnit.SECONDS));
            }
            return outcomes;
        } finally {
            pool.shutdownNow();
        }
    }

    private static void await(final CountDownLatch latch) {
        try {
            latch.await(10, TimeUnit.SECONDS);
        } catch (final InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static final class MutableClock extends Clock {
        private volatile Instant now = Instant.parse("2026-10-23T12:00:00Z");

        void advance(final Duration duration) {
            now = now.plus(duration);
        }

        @Override
        public ZoneOffset getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(final ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }
}
