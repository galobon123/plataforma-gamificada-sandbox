package ar.edu.utn.frc.tup.p4.security.agent;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AgentRateLimiterTest {

    private static final Instant START = Instant.parse("2026-10-11T12:00:00Z");
    private static final Duration WINDOW = Duration.ofSeconds(60);
    private static final int MAX = 3;

    private final MutableClock clock = new MutableClock(START);
    private final AgentRateLimiter limiter = new AgentRateLimiter(MAX, WINDOW, clock);

    @Test
    @DisplayName("Permite hasta el tope de pedidos por job dentro de la ventana")
    void allowsUpToTheLimit() {
        for (int i = 0; i < MAX; i++) {
            assertThat(limiter.tryAcquire(1L).allowed()).isTrue();
        }
    }

    @Test
    @DisplayName("El pedido que supera el tope se rechaza con los segundos que faltan para liberar la ventana")
    void rejectsTheRequestOverTheLimitWithRetryAfter() {
        exhaust(1L);
        clock.advance(Duration.ofSeconds(15));

        final AgentRateLimiter.Decision decision = limiter.tryAcquire(1L);

        assertThat(decision.allowed()).isFalse();
        assertThat(decision.retryAfterSeconds()).isEqualTo(45);
    }

    @Test
    @DisplayName("El Retry-After redondea hacia arriba y nunca es cero")
    void retryAfterRoundsUpAndIsNeverZero() {
        exhaust(1L);
        clock.advance(Duration.ofMillis(59_900));

        assertThat(limiter.tryAcquire(1L).retryAfterSeconds()).isEqualTo(1);
    }

    @Test
    @DisplayName("Al vencer la ventana el job vuelve a tener cupo completo")
    void windowResetsAfterItExpires() {
        exhaust(1L);
        clock.advance(WINDOW);

        for (int i = 0; i < MAX; i++) {
            assertThat(limiter.tryAcquire(1L).allowed()).isTrue();
        }
        assertThat(limiter.tryAcquire(1L).allowed()).isFalse();
    }

    @Test
    @DisplayName("Agotar el cupo de un job no afecta a otro job")
    void jobsAreIndependent() {
        exhaust(1L);

        assertThat(limiter.tryAcquire(2L).allowed()).isTrue();
    }

    @Test
    @DisplayName("Las ventanas vencidas se descartan para que la memoria no crezca sin fin")
    void expiredWindowsAreEvicted() {
        limiter.tryAcquire(1L);
        limiter.tryAcquire(2L);
        clock.advance(WINDOW);

        limiter.tryAcquire(3L);

        assertThat(limiter.trackedJobs()).isEqualTo(1);
    }

    @Test
    @DisplayName("Un tope o una ventana no positivos se rechazan al construir")
    void rejectsNonPositiveConfiguration() {
        assertThatThrownBy(() -> new AgentRateLimiter(0, WINDOW, clock))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new AgentRateLimiter(MAX, Duration.ZERO, clock))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("Un pedido de otro job no barre las ventanas vencidas antes del intervalo de barrido")
    void callForAnotherJobDoesNotSweepBeforeSweepInterval() {
        clock.advance(Duration.ofSeconds(10));
        limiter.tryAcquire(1L);

        clock.advance(Duration.ofSeconds(50));
        limiter.tryAcquire(2L);

        clock.advance(Duration.ofSeconds(15));
        limiter.tryAcquire(2L);

        assertThat(limiter.trackedJobs()).isEqualTo(2);
    }

    @Test
    @DisplayName("Las entradas de jobs inactivos se descartan luego de transcurrido el intervalo de barrido")
    void idleJobsAreEvictedAfterSweepInterval() {
        clock.advance(Duration.ofSeconds(10));
        limiter.tryAcquire(1L);

        clock.advance(Duration.ofSeconds(50));
        limiter.tryAcquire(2L);

        clock.advance(Duration.ofSeconds(15));
        limiter.tryAcquire(2L);
        assertThat(limiter.trackedJobs()).isEqualTo(2);

        clock.advance(Duration.ofSeconds(50));
        limiter.tryAcquire(2L);

        assertThat(limiter.trackedJobs()).isEqualTo(1);
    }

    @Test
    @DisplayName("Con límite Integer.MAX_VALUE, superarlo se rechaza y el contador no desborda a negativo")
    void limitAtMaxIntRejectsOnceExceededInsteadOfWrapping() {
        final AgentRateLimiter hugeLimit = new AgentRateLimiter(Integer.MAX_VALUE, WINDOW, clock);
        hugeLimit.seedWindow(1L, new AgentRateLimiter.Window(START, Integer.MAX_VALUE));

        final AgentRateLimiter.Decision decision = hugeLimit.tryAcquire(1L);

        assertThat(decision.allowed()).isFalse();
        assertThat(hugeLimit.trackedWindow(1L).count()).isGreaterThan(Integer.MAX_VALUE);
    }

    @Test
    @DisplayName("Un contador cercano a Integer.MAX_VALUE se mantiene rechazado y no desborda a negativo")
    void counterNearMaxIntSaturatesAndNeverWraps() {
        limiter.seedWindow(1L, new AgentRateLimiter.Window(START, Integer.MAX_VALUE));

        final AgentRateLimiter.Decision decision = limiter.tryAcquire(1L);

        assertThat(decision.allowed()).isFalse();
        assertThat(decision.retryAfterSeconds()).isEqualTo(60);
        assertThat(limiter.trackedWindow(1L).count()).isEqualTo(MAX + 1);

        final AgentRateLimiter.Decision secondDecision = limiter.tryAcquire(1L);
        assertThat(secondDecision.allowed()).isFalse();
        assertThat(secondDecision.retryAfterSeconds()).isEqualTo(60);
        assertThat(limiter.trackedWindow(1L).count()).isEqualTo(MAX + 1);
    }

    @Test
    @DisplayName("El contador satura en maxRequests + 1 y no sigue incrementando")
    void counterSaturatesAtMaxRequestsPlusOne() {
        for (int i = 0; i < MAX + 5; i++) {
            limiter.tryAcquire(1L);
        }

        assertThat(limiter.trackedWindow(1L).count()).isEqualTo(MAX + 1);
    }

    private void exhaust(final long jobId) {
        for (int i = 0; i < MAX; i++) {
            limiter.tryAcquire(jobId);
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
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(final ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return currentInstant;
        }
    }
}
