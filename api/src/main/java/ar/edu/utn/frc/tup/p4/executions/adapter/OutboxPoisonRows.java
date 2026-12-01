package ar.edu.utn.frc.tup.p4.executions.adapter;

import ar.edu.utn.frc.tup.p4.executions.adapter.persistence.OutboxMessageEntity;
import ar.edu.utn.frc.tup.p4.executions.adapter.persistence.SpringDataOutboxRepository;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

/**
 * Componente que gestiona y persiste el rastreo de fallos consecutivos por fila
 * de outbox y transiciona filas a cuarentena persistente en la base de datos (issue #397).
 */
public class OutboxPoisonRows {

    /** Administrador de transacciones no operacional para pruebas unitarias. */
    private static final PlatformTransactionManager NOOP_TX_MANAGER = new AbstractPlatformTransactionManager() {
        @Override
        protected Object doGetTransaction() {
            return new Object();
        }

        @Override
        protected void doBegin(final Object transaction, final TransactionDefinition definition) {
            // No-op para pruebas sin contexto Spring
        }

        @Override
        protected void doCommit(final DefaultTransactionStatus status) {
            // No-op para pruebas sin contexto Spring
        }

        @Override
        protected void doRollback(final DefaultTransactionStatus status) {
            // No-op para pruebas sin contexto Spring
        }
    };

    /** Cantidad máxima de reintentos antes de poner la fila en cuarentena. */
    private final int maxAttempts;

    /** Repositorio Spring Data del outbox (opcional para pruebas unitarias). */
    private final SpringDataOutboxRepository outboxRepository;

    /** Template para transacciones aisladas al persistir fallos y cuarentena. */
    private final TransactionTemplate transactions;

    /** Fuente de tiempo inyectada para fijar {@code quarantined_at}. */
    private Clock clock;

    /** Mapa concurrente en memoria utilizado cuando no se inyecta repositorio. */
    private final ConcurrentMap<UUID, Integer> inMemoryFailureCounts = new ConcurrentHashMap<>();

    /**
     * Construye el rastreador de filas venenosas con persistencia en base de datos.
     *
     * @param repository repositorio Spring Data del outbox
     * @param transactionManager administrador de transacciones para aislar escrituras
     * @param timeSource reloj para fijar marca temporal de cuarentena
     * @param configuredMaxAttempts máximo de intentos fallidos antes de cuarentena
     */
    public OutboxPoisonRows(final SpringDataOutboxRepository repository,
                            final PlatformTransactionManager transactionManager,
                            final Clock timeSource,
                            final int configuredMaxAttempts) {
        if (configuredMaxAttempts <= 0) {
            throw new IllegalArgumentException("maxAttempts must be positive");
        }
        this.maxAttempts = configuredMaxAttempts;
        this.outboxRepository = repository;
        this.transactions = new TransactionTemplate(
                transactionManager != null ? transactionManager : NOOP_TX_MANAGER);
        this.clock = timeSource != null ? timeSource : Clock.systemUTC();
    }

    /**
     * Construye el rastreador usando el reloj por defecto del sistema UTC.
     *
     * @param repository repositorio Spring Data del outbox
     * @param transactionManager administrador de transacciones
     * @param configuredMaxAttempts máximo de intentos fallidos antes de cuarentena
     */
    public OutboxPoisonRows(final SpringDataOutboxRepository repository,
                            final PlatformTransactionManager transactionManager,
                            final int configuredMaxAttempts) {
        this(repository, transactionManager, Clock.systemUTC(), configuredMaxAttempts);
    }

    /**
     * Constructor para pruebas unitarias en memoria.
     *
     * @param configuredMaxAttempts máximo de intentos fallidos antes de cuarentena
     */
    public OutboxPoisonRows(final int configuredMaxAttempts) {
        this(null, null, Clock.systemUTC(), configuredMaxAttempts);
    }

    /**
     * Actualiza el reloj usado para marcas temporales de cuarentena.
     *
     * @param poisonClock el reloj a usar
     */
    public void setClock(final Clock poisonClock) {
        this.clock = Objects.requireNonNull(poisonClock, "poisonClock");
    }

    /**
     * Registra un fallo de procesamiento para la fila dada en la base de datos.
     *
     * @param id identificador de la fila de outbox
     * @return true si la fila acaba de alcanzar el umbral de cuarentena
     */
    public boolean recordFailure(final UUID id) {
        return recordFailure(id, null);
    }

    /**
     * Registra un fallo de procesamiento con detalle del error ocurrido.
     *
     * @param id identificador de la fila de outbox
     * @param error mensaje o detalle del error
     * @return true si la fila acaba de alcanzar el umbral de cuarentena
     */
    public boolean recordFailure(final UUID id, final String error) {
        Objects.requireNonNull(id, "id");
        if (outboxRepository == null) {
            int count = inMemoryFailureCounts.compute(id, (key, current) -> (current == null ? 0 : current) + 1);
            return count == maxAttempts;
        }
        return Boolean.TRUE.equals(transactions.execute(status -> recordFailureInDb(id, error)));
    }

    private boolean recordFailureInDb(final UUID id, final String error) {
        Optional<OutboxMessageEntity> entityOpt = outboxRepository.findById(id);
        return entityOpt.map(entity -> recordFailure(entity, error)).orElse(false);
    }

    /**
     * Registra un fallo de procesamiento directamente sobre la entidad en memoria y persiste.
     *
     * @param row entidad JPA de la fila de outbox
     * @param error mensaje o detalle del error
     * @return true si la fila acaba de alcanzar el umbral de cuarentena
     */
    public boolean recordFailure(final OutboxMessageEntity row, final String error) {
        Objects.requireNonNull(row, "row");
        if (outboxRepository == null) {
            return recordFailure(row.getId(), error);
        }
        return Boolean.TRUE.equals(transactions.execute(status -> recordFailureEntity(row, error)));
    }

    private boolean recordFailureEntity(final OutboxMessageEntity row, final String error) {
        int newAttempts = row.getAttempts() + 1;
        boolean justQuarantined = newAttempts == maxAttempts;
        if (newAttempts >= maxAttempts) {
            row.markQuarantined(clock.instant(), error);
        } else {
            row.recordAttemptFailure(error);
        }
        outboxRepository.save(row);
        return justQuarantined;
    }

    /**
     * Consulta si una fila se encuentra actualmente en estado de cuarentena persistente.
     *
     * @param id identificador de la fila de outbox
     * @return true si la fila tiene estado QUARANTINED
     */
    public boolean isQuarantined(final UUID id) {
        Objects.requireNonNull(id, "id");
        if (outboxRepository == null) {
            Integer count = inMemoryFailureCounts.get(id);
            return count != null && count >= maxAttempts;
        }
        return outboxRepository.findById(id)
                .map(entity -> OutboxMessageEntity.QUARANTINED_STATUS.equals(entity.getStatus()))
                .orElse(false);
    }

    /**
     * Notificación de éxito en la publicación; la fila ya se marca PUBLISHED en DB.
     *
     * @param id identificador de la fila de outbox
     */
    public void recordSuccess(final UUID id) {
        Objects.requireNonNull(id, "id");
        inMemoryFailureCounts.remove(id);
    }
}
