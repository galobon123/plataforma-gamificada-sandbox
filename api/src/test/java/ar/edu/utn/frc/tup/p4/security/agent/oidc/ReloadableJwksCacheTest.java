package ar.edu.utn.frc.tup.p4.security.agent.oidc;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.NoSuchAlgorithmException;
import java.security.PublicKey;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ReloadableJwksCacheTest {

    private PublicKey key1;
    private PublicKey key2;

    @BeforeEach
    void setUp() throws NoSuchAlgorithmException {
        final KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        final KeyPair pair1 = generator.generateKeyPair();
        final KeyPair pair2 = generator.generateKeyPair();
        this.key1 = pair1.getPublic();
        this.key2 = pair2.getPublic();
    }

    @Test
    @DisplayName("CA1: Un kid existente en cache se entrega directamente sin llamar al fetcher")
    void returnsCachedKeyWhenKidExists() {
        final Map<String, PublicKey> initialKeys = Map.of("kid-1", key1);
        final CountingJwksFetcher fetcher = new CountingJwksFetcher(initialKeys);
        final ReloadableJwksCache cache = new ReloadableJwksCache(fetcher, Duration.ofSeconds(5), initialKeys, Clock.systemUTC());

        final PublicKey resolvedKey = cache.getKey("kid-1");

        assertThat(resolvedKey).isEqualTo(key1);
        assertThat(fetcher.getCallCount()).isZero();
    }

    @Test
    @DisplayName("CA2: Un kid desconocido recarga el JWKS y retorna la clave si ahora existe")
    void reloadsJwksWhenKidUnknownAndReturnsKeyIfPresentAfterReload() {
        final CountingJwksFetcher fetcher = new CountingJwksFetcher(Map.of("kid-1", key1, "kid-2", key2));
        final ReloadableJwksCache cache = new ReloadableJwksCache(fetcher, Duration.ofSeconds(5), Map.of("kid-1", key1), Clock.systemUTC());

        final PublicKey resolvedKey = cache.getKey("kid-2");

        assertThat(resolvedKey).isEqualTo(key2);
        assertThat(fetcher.getCallCount()).isEqualTo(1);

        // Segunda llamada a kid-2 usa la cache y no vuelve a llamar al fetcher
        final PublicKey cachedSecondCall = cache.getKey("kid-2");
        assertThat(cachedSecondCall).isEqualTo(key2);
        assertThat(fetcher.getCallCount()).isEqualTo(1);
    }

    @Test
    @DisplayName("La recarga reemplaza el snapshot y elimina claves retiradas del JWKS")
    void replacesCachedSnapshotAndRemovesRetiredKeys() {
        final CountingJwksFetcher fetcher = new CountingJwksFetcher(Map.of("kid-2", key2));
        final ReloadableJwksCache cache = new ReloadableJwksCache(fetcher, Duration.ofSeconds(5),
                Map.of("kid-1", key1), Clock.systemUTC());

        assertThat(cache.getKey("kid-2")).isEqualTo(key2);

        assertThatThrownBy(() -> cache.getKey("kid-1"))
                .isInstanceOf(UnknownKeyIdException.class)
                .hasMessageContaining("kid-1");
        assertThat(fetcher.getCallCount()).isEqualTo(1);
    }

    @Test
    @DisplayName("CA3: Un kid desconocido recarga el JWKS y, si sigue desconocido, lanza UnknownKeyIdException")
    void throwsUnknownKeyIdExceptionWhenKidStillUnknownAfterReload() {
        final CountingJwksFetcher fetcher = new CountingJwksFetcher(Map.of("kid-1", key1));
        final ReloadableJwksCache cache = new ReloadableJwksCache(fetcher, Duration.ofSeconds(5), Map.of("kid-1", key1), Clock.systemUTC());

        assertThatThrownBy(() -> cache.getKey("kid-inexistente"))
                .isInstanceOf(UnknownKeyIdException.class)
                .hasMessageContaining("kid-inexistente");

        assertThat(fetcher.getCallCount()).isEqualTo(1);
    }

    @Test
    @DisplayName("Lanza JwksUnavailableException si el fetcher falla al consultar las claves remotas")
    void throwsJwksUnavailableExceptionWhenFetcherFails() {
        final JwksFetcher failingFetcher = () -> {
            throw new IllegalStateException("Error de red conectando con GitHub OIDC JWKS");
        };
        final ReloadableJwksCache cache = new ReloadableJwksCache(failingFetcher, Duration.ofSeconds(5), Map.of(), Clock.systemUTC());

        assertThatThrownBy(() -> cache.getKey("kid-1"))
                .isInstanceOf(JwksUnavailableException.class)
                .hasMessageContaining("kid-1")
                .hasCauseInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("Conserva las claves anteriores en caché si la recarga remota devuelve un JWKS vacío")
    void preservesCachedKeysWhenReloadReturnsEmptyJwks() {
        final CountingJwksFetcher fetcher = new CountingJwksFetcher(Map.of());
        final ReloadableJwksCache cache = new ReloadableJwksCache(fetcher, Duration.ofSeconds(5), Map.of("kid-1", key1), Clock.systemUTC());

        // Pedir kid-2 dispara recarga que devuelve mapa vacío -> lanza UnknownKeyIdException
        assertThatThrownBy(() -> cache.getKey("kid-2"))
                .isInstanceOf(UnknownKeyIdException.class)
                .hasMessageContaining("kid-2");

        assertThat(fetcher.getCallCount()).isEqualTo(1);

        // La clave kid-1 previa sigue disponible en cache
        assertThat(cache.getKey("kid-1")).isEqualTo(key1);
        assertThat(fetcher.getCallCount()).isEqualTo(1);
    }

    @Test
    @DisplayName("Dos peticiones seguidas con fetcher fallando activan el backoff y hacen un solo fetch")
    void consecutiveFailedFetchesTriggerOnlyOneRemoteCallDueToBackoff() {
        final AtomicInteger fetchCount = new AtomicInteger(0);
        final JwksFetcher failingFetcher = () -> {
            fetchCount.incrementAndGet();
            throw new IllegalStateException("Fallo de red transitorio hacia GitHub");
        };
        final MutableClock clock = new MutableClock(Instant.parse("2026-10-06T10:00:00Z"));
        final ReloadableJwksCache cache = new ReloadableJwksCache(failingFetcher, Duration.ofSeconds(10),
                Duration.ofSeconds(1), Duration.ofSeconds(2), Duration.ofMinutes(15), Map.of(), clock);

        // Primer intento dispara fetch y falla
        assertThatThrownBy(() -> cache.getKey("kid-fail-1"))
                .isInstanceOf(JwksUnavailableException.class);
        assertThat(fetchCount.get()).isEqualTo(1);

        // Segundo intento inmediato (dentro del backoff de 1s) no dispara un segundo fetch
        assertThatThrownBy(() -> cache.getKey("kid-fail-2"))
                .isInstanceOf(JwksUnavailableException.class)
                .hasMessageContaining("backoff active");
        assertThat(fetchCount.get()).isEqualTo(1);

        // Pasado el backoff de 1s, el siguiente intento dispara un nuevo fetch
        clock.advance(Duration.ofMillis(1100));
        assertThatThrownBy(() -> cache.getKey("kid-fail-3"))
                .isInstanceOf(JwksUnavailableException.class);
        assertThat(fetchCount.get()).isEqualTo(2);
    }

    @Test
    @DisplayName("Dos hilos concurrentes en arranque en frío obtienen la clave exitosamente con un solo fetch")
    void concurrentRequestsOnColdStartBothSucceedWithSingleFetch() throws Exception {
        final CountingJwksFetcher fetcher = new CountingJwksFetcher(Map.of("kid-cold", key1));
        final ReloadableJwksCache cache = new ReloadableJwksCache(fetcher, Duration.ofSeconds(5),
                Duration.ofSeconds(1), Duration.ofSeconds(2), Duration.ofMinutes(15), Map.of(), Clock.systemUTC());

        final CountDownLatch startLatch = new CountDownLatch(1);
        final CompletableFuture<PublicKey> future1 = CompletableFuture.supplyAsync(() -> {
            try {
                startLatch.await(3, TimeUnit.SECONDS);
                return cache.getKey("kid-cold");
            } catch (final InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new RuntimeException(e);
            }
        });

        final CompletableFuture<PublicKey> future2 = CompletableFuture.supplyAsync(() -> {
            try {
                startLatch.await(3, TimeUnit.SECONDS);
                return cache.getKey("kid-cold");
            } catch (final InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new RuntimeException(e);
            }
        });

        startLatch.countDown();

        final PublicKey res1 = future1.get(5, TimeUnit.SECONDS);
        final PublicKey res2 = future2.get(5, TimeUnit.SECONDS);

        assertThat(res1).isEqualTo(key1);
        assertThat(res2).isEqualTo(key1);
        assertThat(fetcher.getCallCount()).isEqualTo(1);
    }

    @Test
    @DisplayName("Falla con JwksUnavailableException si expira el lock timeout esperando a otro hilo")
    void failsWithJwksUnavailableWhenLockTimeoutExpires() throws Exception {
        final CountDownLatch fetchStartedLatch = new CountDownLatch(1);
        final CountDownLatch blockFetchLatch = new CountDownLatch(1);

        final JwksFetcher slowFetcher = () -> {
            fetchStartedLatch.countDown();
            try {
                blockFetchLatch.await(5, TimeUnit.SECONDS);
            } catch (final InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return Map.of("kid-slow", key1);
        };

        final ReloadableJwksCache cache = new ReloadableJwksCache(slowFetcher, Duration.ofSeconds(5),
                Duration.ofSeconds(1), Duration.ofMillis(100), Duration.ofMinutes(15), Map.of(), Clock.systemUTC());

        final CompletableFuture<Void> backgroundTask = CompletableFuture.runAsync(() -> {
            try {
                cache.getKey("kid-slow");
            } catch (final Exception ignored) {
                // ignorar
            }
        });

        assertThat(fetchStartedLatch.await(3, TimeUnit.SECONDS)).isTrue();

        try {
            assertThatThrownBy(() -> cache.getKey("kid-otro"))
                    .isInstanceOf(JwksUnavailableException.class)
                    .hasMessageContaining("JWKS reload already in progress");
        } finally {
            blockFetchLatch.countDown();
            backgroundTask.join();
        }
    }

    @Test
    @DisplayName("Recarga las claves si el TTL del caché ha expirado")
    void triggersReloadWhenCacheTtlExpires() {
        final CountingJwksFetcher fetcher = new CountingJwksFetcher(Map.of("kid-1", key1));
        final MutableClock clock = new MutableClock(Instant.parse("2026-10-06T10:00:00Z"));
        final ReloadableJwksCache cache = new ReloadableJwksCache(fetcher, Duration.ofSeconds(5),
                Duration.ofSeconds(1), Duration.ofSeconds(2), Duration.ofMinutes(15), Map.of(), clock);

        // Primer acceso -> recarga inicial
        assertThat(cache.getKey("kid-1")).isEqualTo(key1);
        assertThat(fetcher.getCallCount()).isEqualTo(1);

        // Acceso a los 5 minutos -> usa cache
        clock.advance(Duration.ofMinutes(5));
        assertThat(cache.getKey("kid-1")).isEqualTo(key1);
        assertThat(fetcher.getCallCount()).isEqualTo(1);

        // Acceso a los 16 minutos (TTL vencido) -> dispara recarga para asegurar claves vigentes
        clock.advance(Duration.ofMinutes(11));
        assertThat(cache.getKey("kid-1")).isEqualTo(key1);
        assertThat(fetcher.getCallCount()).isEqualTo(2);
    }

    @Test
    @DisplayName("TTL vencido con proveedor fallando entrega la clave cacheada en lugar de rechazar")
    void returnsCachedKeyWhenTtlExpiredAndFetcherFails() {
        final AtomicInteger fetchCount = new AtomicInteger(0);
        final JwksFetcher intermittentFetcher = () -> {
            if (fetchCount.incrementAndGet() > 1) {
                throw new IllegalStateException("GitHub OIDC endpoint no disponible temporalmente");
            }
            return Map.of("kid-1", key1);
        };
        final MutableClock clock = new MutableClock(Instant.parse("2026-10-06T10:00:00Z"));
        final ReloadableJwksCache cache = new ReloadableJwksCache(intermittentFetcher, Duration.ofSeconds(5),
                Duration.ofSeconds(1), Duration.ofSeconds(2), Duration.ofMinutes(15), Map.of(), clock);

        // Primer acceso -> éxito inicial
        assertThat(cache.getKey("kid-1")).isEqualTo(key1);
        assertThat(fetchCount.get()).isEqualTo(1);

        // Avanzar más allá del TTL (16 min) -> el fetcher falla pero entrega la clave previa
        clock.advance(Duration.ofMinutes(16));
        final PublicKey fallbackKey = cache.getKey("kid-1");
        assertThat(fallbackKey).isEqualTo(key1);
        assertThat(fetchCount.get()).isEqualTo(2);
    }

    @Test
    @DisplayName("Un retroceso del reloj de pared no bloquea ni enmudece la recarga")
    void clockStepBackwardDoesNotBlockFetch() {
        final AtomicInteger fetchCount = new AtomicInteger(0);
        final JwksFetcher rotatingFetcher = () -> {
            fetchCount.incrementAndGet();
            if (fetchCount.get() == 1) {
                return Map.of("kid-1", key1);
            }
            return Map.of("kid-1", key1, "kid-2", key2);
        };
        final MutableClock clock = new MutableClock(Instant.parse("2026-10-06T10:00:00Z"));
        final ReloadableJwksCache cache = new ReloadableJwksCache(rotatingFetcher, Duration.ofSeconds(5), Map.of(), clock);

        // Primer fetch exitoso
        assertThat(cache.getKey("kid-1")).isEqualTo(key1);
        assertThat(fetchCount.get()).isEqualTo(1);

        // Reloj retrocede 1 hora (ej. NTP o resume de VM)
        clock.advance(Duration.ofHours(-1));

        // Pedir kid-2 con reloj atrasado debe seguir funcionando y no quedar bloqueado por Duration negativa
        assertThat(cache.getKey("kid-2")).isEqualTo(key2);
        assertThat(fetchCount.get()).isEqualTo(2);
    }

    @Test
    @DisplayName("Respeta el cooldown entre recargas consecutivas provocadas por kids desconocidos")
    void respectsCooldownBetweenConsecutiveReloads() {
        final CountingJwksFetcher fetcher = new CountingJwksFetcher(Map.of("kid-1", key1));
        final MutableClock clock = new MutableClock(Instant.parse("2026-10-06T10:00:00Z"));
        final ReloadableJwksCache cache = new ReloadableJwksCache(fetcher, Duration.ofSeconds(10), Map.of(), clock);

        // Primer kid desconocido -> dispara recarga (fetcher count = 1)
        assertThatThrownBy(() -> cache.getKey("kid-desconocido-1"))
                .isInstanceOf(UnknownKeyIdException.class);
        assertThat(fetcher.getCallCount()).isEqualTo(1);

        // Segundo kid desconocido 2 segundos después (dentro del cooldown de 10s) -> no dispara fetcher adicional
        clock.advance(Duration.ofSeconds(2));
        assertThatThrownBy(() -> cache.getKey("kid-desconocido-2"))
                .isInstanceOf(UnknownKeyIdException.class);
        assertThat(fetcher.getCallCount()).isEqualTo(1);

        // Tercer kid desconocido 11 segundos después (fuera del cooldown) -> dispara recarga (fetcher count = 2)
        clock.advance(Duration.ofSeconds(9));
        assertThatThrownBy(() -> cache.getKey("kid-desconocido-3"))
                .isInstanceOf(UnknownKeyIdException.class);
        assertThat(fetcher.getCallCount()).isEqualTo(2);
    }

    @Test
    @DisplayName("Rechaza identificadores kid nulos o en blanco")
    void rejectsNullOrBlankKid() {
        final CountingJwksFetcher fetcher = new CountingJwksFetcher(Map.of());
        final ReloadableJwksCache cache = new ReloadableJwksCache(fetcher, Duration.ofSeconds(5), Map.of(), Clock.systemUTC());

        assertThatThrownBy(() -> cache.getKey(null))
                .isInstanceOf(UnknownKeyIdException.class);

        assertThatThrownBy(() -> cache.getKey(""))
                .isInstanceOf(UnknownKeyIdException.class);

        assertThatThrownBy(() -> cache.getKey("   "))
                .isInstanceOf(UnknownKeyIdException.class);

        assertThat(fetcher.getCallCount()).isZero();
    }

    private static final class CountingJwksFetcher implements JwksFetcher {
        private final Map<String, PublicKey> keysToReturn;
        private final AtomicInteger callCount = new AtomicInteger(0);

        CountingJwksFetcher(final Map<String, PublicKey> keysToReturn) {
            this.keysToReturn = new HashMap<>(keysToReturn);
        }

        @Override
        public Map<String, PublicKey> fetchKeys() {
            callCount.incrementAndGet();
            return new HashMap<>(keysToReturn);
        }

        int getCallCount() {
            return callCount.get();
        }
    }

    private static final class MutableClock extends Clock {
        private Instant currentInstant;

        MutableClock(final Instant initialInstant) {
            super();
            this.currentInstant = initialInstant;
        }

        void advance(final Duration duration) {
            this.currentInstant = this.currentInstant.plus(duration);
        }

        @Override
        public ZoneOffset getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(final java.time.ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return currentInstant;
        }
    }
}
