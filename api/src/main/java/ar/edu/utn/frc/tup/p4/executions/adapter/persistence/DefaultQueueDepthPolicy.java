package ar.edu.utn.frc.tup.p4.executions.adapter.persistence;

import ar.edu.utn.frc.tup.p4.executions.domain.ExecutionStatus;
import ar.edu.utn.frc.tup.p4.executions.domain.port.QueueDepthPolicy;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Política de profundidad máxima de cola contando ejecuciones en QUEUED
 * (T-05-19, CA6). El lock advisory serializa el conteo contra el insert
 * posterior, dentro de la misma transacción del caller, para que dos
 * requests concurrentes no lean el mismo conteo y sobrepasen el tope
 * (PR #66 review).
 *
 * <p>El contador es GLOBAL: las ejecuciones del camino {@code source}
 * (HU-1.1-T3) nacen y permanecen en QUEUED, así que consumen el mismo tope que
 * las del camino {@code files[]} retirado (issue 205, PR #213). Es
 * intencional —la cola mide capacidad del worker, no una forma de request—
 * pero una ráfaga de {@code source} puede acercar el tope global más rápido de
 * lo que sugiere el nombre. Si el equipo quiere contadores separados, hay que
 * dividir este conteo.
 */
@Component
public final class DefaultQueueDepthPolicy implements QueueDepthPolicy {

    /** Clave fija del lock advisory: un único contador global de cola. */
    private static final long QUEUE_DEPTH_LOCK_KEY = 424_242L;

    /** Repositorio Spring Data para consultar el conteo en QUEUED. */
    private final SpringDataExecutionRepository springDataRepository;

    /** Tope máximo permitido de ejecuciones en QUEUED. */
    private final long maxQueueDepth;

    /** Tiempo sugerido de espera en segundos para Retry-After. */
    private final long retryAfterSeconds;

    /**
     * Construye la política con el repositorio y parámetros configurados.
     *
     * @param repository repositorio Spring Data para consultar conteos
     * @param maxDepth tope máximo de ejecuciones en QUEUED
     * @param retryAfter tiempo sugerido de espera en segundos
     */
    public DefaultQueueDepthPolicy(
            final SpringDataExecutionRepository repository,
            @Value("${app.execution.max-queue-depth:100}") final long maxDepth,
            @Value("${app.execution.queue-full-retry-after-seconds:30}") final long retryAfter) {
        if (maxDepth <= 0) {
            throw new IllegalArgumentException("maxQueueDepth must be positive");
        }
        if (retryAfter <= 0) {
            throw new IllegalArgumentException("retryAfterSeconds must be positive");
        }
        this.springDataRepository = repository;
        this.maxQueueDepth = maxDepth;
        this.retryAfterSeconds = retryAfter;
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public boolean isUnderLimit() {
        springDataRepository.acquireQueueDepthLock(QUEUE_DEPTH_LOCK_KEY);
        final long queuedCount = springDataRepository.countByStatus(ExecutionStatus.QUEUED.name());
        return queuedCount < maxQueueDepth;
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public long getRetryAfterSeconds() {
        return retryAfterSeconds;
    }
}
