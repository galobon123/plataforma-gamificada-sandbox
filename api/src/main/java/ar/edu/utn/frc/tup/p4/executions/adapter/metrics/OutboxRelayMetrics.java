package ar.edu.utn.frc.tup.p4.executions.adapter.metrics;

import ar.edu.utn.frc.tup.p4.executions.adapter.persistence.SpringDataOutboxRepository;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;

/**
 * Métricas Micrometer para el relay del outbox (Issue #397, Issue #558, Issue #563).
 * Registra gauges para mensajes pendientes, antigüedad del mensaje
 * pendiente más viejo, mensajes en cuarentena y mensajes pendientes que esperan un
 * reintento tras un fallo transitorio (issue #563), y un contador de fallas
 * de publicación (issue #558), con una caché de corta duración para no sobrecargar PostgreSQL.
 */
@Component
public class OutboxRelayMetrics {

    /** Nombre de la métrica contadora de fallas de publicación. */
    public static final String PUBLISH_FAILURES_METRIC = "outbox.publish.failures";

    /** Duración de la caché para consultas de métricas (2 segundos). */
    private static final Duration CACHE_TTL = Duration.ofSeconds(2);

    /** Logger de la clase. */
    private static final Logger LOG = LoggerFactory.getLogger(OutboxRelayMetrics.class);

    /** Repositorio Spring Data del outbox. */
    private final SpringDataOutboxRepository repository;

    /** Fuente de tiempo inyectada para el cálculo de antigüedad. */
    private final Clock clock;

    /** Contador de fallas de publicación del outbox. */
    private final Counter publishFailuresCounter;

    /** Conteo en caché de mensajes pendientes. */
    private Long cachedPendingCount;

    /** Marca temporal del último refresco de pendientes. */
    private Instant lastPendingFetchTime;

    /** Indica si falló la última consulta de pendientes. */
    private boolean lastPendingFetchFailed;

    /** Conteo en caché de mensajes en cuarentena. */
    private Long cachedQuarantinedCount;

    /** Marca temporal del último refresco de cuarentena. */
    private Instant lastQuarantinedFetchTime;

    /** Indica si falló la última consulta de cuarentena. */
    private boolean lastQuarantinedFetchFailed;

    /** Conteo en caché de mensajes pendientes con reintento programado. */
    private Long cachedRetryingCount;

    /** Marca temporal del último refresco de reintentos programados. */
    private Instant lastRetryingFetchTime;

    /** Indica si falló la última consulta de reintentos programados. */
    private boolean lastRetryingFetchFailed;

    /** Marca temporal de creación del mensaje pendiente más viejo en caché. */
    private Optional<Instant> cachedOldestPendingCreatedAt = Optional.empty();

    /** Marca temporal del último refresco de antigüedad más vieja. */
    private Instant lastOldestPendingFetchTime;

    /** Indica si falló la última consulta de antigüedad más vieja. */
    private boolean lastOldestPendingFetchFailed;

    /**
     * Construye y registra los gauges y contadores del outbox en el registro Micrometer.
     *
     * @param outboxRepository repositorio para consultar estados de outbox
     * @param registry registro Micrometer donde exponer las métricas
     * @param timeSource reloj de la aplicación
     */
    @Autowired
    public OutboxRelayMetrics(final SpringDataOutboxRepository outboxRepository,
                              final MeterRegistry registry,
                              final Clock timeSource) {
        this.repository = Objects.requireNonNull(outboxRepository, "outboxRepository must not be null");
        this.clock = Objects.requireNonNull(timeSource, "clock must not be null");
        Objects.requireNonNull(registry, "registry must not be null");

        Gauge.builder("outbox.messages.pending", this, OutboxRelayMetrics::getPendingCount)
                .description("Number of outbox messages pending publication")
                .register(registry);

        Gauge.builder("outbox.messages.retrying", this, OutboxRelayMetrics::getRetryingCount)
                .description("Number of pending outbox messages waiting for a retry after a transient failure")
                .register(registry);

        Gauge.builder("outbox.messages.oldest.pending.age.seconds", this,
                        OutboxRelayMetrics::getOldestPendingAgeSeconds)
                .description("Age in seconds of the oldest pending outbox message")
                .register(registry);

        Gauge.builder("outbox.messages.quarantined", this, OutboxRelayMetrics::getQuarantinedCount)
                .description("Number of outbox messages in quarantine")
                .register(registry);

        this.publishFailuresCounter = Counter.builder(PUBLISH_FAILURES_METRIC)
                .description("Number of failures publishing outbox messages")
                .register(registry);
    }

    /**
     * Incrementa el contador de fallas de publicación del outbox (Issue #558).
     */
    public void recordPublishFailure() {
        publishFailuresCounter.increment();
    }

    /**
     * Retorna la cantidad de mensajes pendientes de publicación.
     *
     * @return cantidad de mensajes pendientes, o NaN si falla la base
     */
    public double getPendingCount() {
        Optional<Long> countOpt = getOrRefreshPendingCount();
        return countOpt.map(Long::doubleValue).orElse(Double.NaN);
    }

    /**
     * Retorna la cantidad de mensajes actualmente en cuarentena.
     *
     * @return cantidad de mensajes en cuarentena, o NaN si falla la base
     */
    public double getQuarantinedCount() {
        Optional<Long> countOpt = getOrRefreshQuarantinedCount();
        return countOpt.map(Long::doubleValue).orElse(Double.NaN);
    }

    /**
     * Retorna la cantidad de mensajes pendientes que esperan un reintento tras un fallo
     * transitorio del broker, la red o la base (issue #563).
     *
     * @return cantidad de mensajes con reintento programado, o NaN si falla la base
     */
    public double getRetryingCount() {
        Optional<Long> countOpt = getOrRefreshRetryingCount();
        return countOpt.map(Long::doubleValue).orElse(Double.NaN);
    }

    /**
     * Retorna la antigüedad en segundos del mensaje pendiente más viejo.
     *
     * @return antigüedad en segundos, 0.0 si no hay pendientes, o NaN si falla la base
     */
    public double getOldestPendingAgeSeconds() {
        Optional<Optional<Instant>> oldestOpt = getOrRefreshOldestPendingCreatedAt();
        if (oldestOpt.isEmpty()) {
            return Double.NaN;
        }
        Optional<Instant> oldest = oldestOpt.get();
        if (oldest.isEmpty()) {
            return 0.0;
        }
        Duration age = Duration.between(oldest.get(), clock.instant());
        long seconds = age.getSeconds();
        return seconds < 0 ? 0.0 : (double) seconds;
    }

    private synchronized Optional<Long> getOrRefreshPendingCount() {
        Instant now = clock.instant();
        if (lastPendingFetchTime != null
                && Duration.between(lastPendingFetchTime, now).compareTo(CACHE_TTL) < 0) {
            if (lastPendingFetchFailed) {
                return Optional.empty();
            }
            return Optional.ofNullable(cachedPendingCount);
        }
        this.lastPendingFetchTime = now;
        Optional<Long> fetched = fetchPendingCount();
        if (fetched.isPresent()) {
            this.cachedPendingCount = fetched.get();
            this.lastPendingFetchFailed = false;
            return fetched;
        } else {
            this.lastPendingFetchFailed = true;
            return Optional.empty();
        }
    }

    private Optional<Long> fetchPendingCount() {
        try {
            return Optional.of(repository.countPending());
        } catch (Exception ex) {
            LOG.warn("Failed to query outbox pending count: {}", ex.getMessage());
            return Optional.empty();
        }
    }

    private synchronized Optional<Long> getOrRefreshQuarantinedCount() {
        Instant now = clock.instant();
        if (lastQuarantinedFetchTime != null
                && Duration.between(lastQuarantinedFetchTime, now).compareTo(CACHE_TTL) < 0) {
            if (lastQuarantinedFetchFailed) {
                return Optional.empty();
            }
            return Optional.ofNullable(cachedQuarantinedCount);
        }
        this.lastQuarantinedFetchTime = now;
        Optional<Long> fetched = fetchQuarantinedCount();
        if (fetched.isPresent()) {
            this.cachedQuarantinedCount = fetched.get();
            this.lastQuarantinedFetchFailed = false;
            return fetched;
        } else {
            this.lastQuarantinedFetchFailed = true;
            return Optional.empty();
        }
    }

    private Optional<Long> fetchQuarantinedCount() {
        try {
            return Optional.of(repository.countQuarantined());
        } catch (Exception ex) {
            LOG.warn("Failed to query outbox quarantined count: {}", ex.getMessage());
            return Optional.empty();
        }
    }

    private synchronized Optional<Long> getOrRefreshRetryingCount() {
        Instant now = clock.instant();
        if (lastRetryingFetchTime != null
                && Duration.between(lastRetryingFetchTime, now).compareTo(CACHE_TTL) < 0) {
            if (lastRetryingFetchFailed) {
                return Optional.empty();
            }
            return Optional.ofNullable(cachedRetryingCount);
        }
        this.lastRetryingFetchTime = now;
        Optional<Long> fetched = fetchRetryingCount();
        if (fetched.isPresent()) {
            this.cachedRetryingCount = fetched.get();
            this.lastRetryingFetchFailed = false;
            return fetched;
        } else {
            this.lastRetryingFetchFailed = true;
            return Optional.empty();
        }
    }

    private Optional<Long> fetchRetryingCount() {
        try {
            return Optional.of(repository.countRetrying());
        } catch (Exception ex) {
            LOG.warn("Failed to query outbox retrying count: {}", ex.getMessage());
            return Optional.empty();
        }
    }

    private synchronized Optional<Optional<Instant>> getOrRefreshOldestPendingCreatedAt() {
        Instant now = clock.instant();
        if (lastOldestPendingFetchTime != null
                && Duration.between(lastOldestPendingFetchTime, now).compareTo(CACHE_TTL) < 0) {
            if (lastOldestPendingFetchFailed) {
                return Optional.empty();
            }
            return Optional.of(cachedOldestPendingCreatedAt);
        }
        this.lastOldestPendingFetchTime = now;
        Optional<Optional<Instant>> fetched = fetchOldestPendingCreatedAt();
        if (fetched.isPresent()) {
            this.cachedOldestPendingCreatedAt = fetched.get();
            this.lastOldestPendingFetchFailed = false;
            return fetched;
        } else {
            this.lastOldestPendingFetchFailed = true;
            return Optional.empty();
        }
    }

    private Optional<Optional<Instant>> fetchOldestPendingCreatedAt() {
        try {
            return Optional.of(repository.findOldestPendingCreatedAt());
        } catch (Exception ex) {
            LOG.warn("Failed to query oldest pending outbox message age: {}", ex.getMessage());
            return Optional.empty();
        }
    }
}
