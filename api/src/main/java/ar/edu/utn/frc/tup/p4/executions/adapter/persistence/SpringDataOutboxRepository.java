package ar.edu.utn.frc.tup.p4.executions.adapter.persistence;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Repositorio Spring Data de {@link OutboxMessageEntity}.
 */
public interface SpringDataOutboxRepository extends JpaRepository<OutboxMessageEntity, UUID> {

    /**
     * Bloquea filas {@code ExecutionCompleted} pendientes por fecha,
     * excluyendo las que ya están en cuarentena (issue #397) y las que esperan su
     * {@code next_retry_at} tras un fallo transitorio (issue #563).
     *
     * @param batchSize cantidad máxima de filas a devolver
     * @param now instante contra el que se compara {@code next_retry_at}: el reloj de la aplicación, el mismo que lo
     *            escribió, no el {@code now()} de Postgres
     * @return filas ExecutionCompleted pendientes
     */
    @Query(value = "SELECT * FROM outbox_messages WHERE published_at IS NULL "
            + "AND status != 'QUARANTINED' "
            + "AND type = 'ExecutionCompleted' "
            + "AND (next_retry_at IS NULL OR next_retry_at <= :now) "
            + "ORDER BY created_at, id LIMIT :batchSize FOR UPDATE SKIP LOCKED", nativeQuery = true)
    List<OutboxMessageEntity> findPendingOrderedByCreatedAtSkipLocked(@Param("batchSize") int batchSize,
                                                                           @Param("now") Instant now);

    /**
     * Marca atómicamente una fila pendiente como publicada (issue #568).
     * Solo actualiza si la fila sigue en {@code status = 'PENDING'}, evitando
     * pisar cambios concurrentes de otra réplica (incremento de intentos o
     * transición a {@code QUARANTINED}) con el estado de una entidad detached.
     *
     * @param id identificador de la fila
     * @param now instante de publicación
     * @return 1 si la fila estaba en {@code PENDING} y se marcó como publicada, 0 en otro caso
     */
    @Modifying
    @Transactional
    @Query(value = "UPDATE outbox_messages SET status = 'PUBLISHED', published_at = :now, "
            + "next_retry_at = NULL WHERE id = :id AND status = 'PENDING'", nativeQuery = true)
    int markPublished(@Param("id") UUID id, @Param("now") Instant now);

    /**
     * Purga por lotes filas publicadas de outbox anteriores a una fecha de corte (issue #398).
     * Solo borra filas con {@code status = 'PUBLISHED'} y {@code published_at < :cutoff}.
     *
     * @param cutoff fecha límite; se purgan filas con publicación estrictamente anterior
     * @param batchSize tamaño máximo del lote a purgar
     * @return cantidad de filas eliminadas
     */
    @Modifying
    @Transactional
    @Query(value = "WITH candidates AS ("
            + "SELECT id FROM outbox_messages "
            + "WHERE status = 'PUBLISHED' AND published_at IS NOT NULL AND published_at < :cutoff "
            + "ORDER BY published_at ASC LIMIT :batchSize) "
            + "DELETE FROM outbox_messages "
            + "WHERE id IN (SELECT id FROM candidates)", nativeQuery = true)
    int deletePublishedBefore(@Param("cutoff") Instant cutoff, @Param("batchSize") int batchSize);

    /**
     * Devuelve a {@code PENDING} una fila en cuarentena con el contador de intentos en cero
     * (issue #563). {@code last_error} se conserva como rastro de auditoría.
     *
     * @param id identificador de la fila
     * @return 1 si la fila estaba en cuarentena y se reseteó, 0 en otro caso
     */
    @Modifying
    @Transactional
    @Query(value = "UPDATE outbox_messages SET status = 'PENDING', attempts = 0, transient_failures = 0, "
            + "quarantined_at = NULL, next_retry_at = NULL "
            + "WHERE id = :id AND status = 'QUARANTINED'", nativeQuery = true)
    int redriveQuarantinedById(@Param("id") UUID id);

    /**
     * Devuelve a {@code PENDING} las filas puestas en cuarentena dentro de {@code [from, to)}
     * (issue #563), con el mismo reseteo que {@link #redriveQuarantinedById(UUID)}.
     *
     * @param from inicio de la ventana sobre {@code quarantined_at}, inclusivo
     * @param to fin de la ventana, exclusivo
     * @return cantidad de filas reseteadas
     */
    @Modifying
    @Transactional
    @Query(value = "UPDATE outbox_messages SET status = 'PENDING', attempts = 0, transient_failures = 0, "
            + "quarantined_at = NULL, next_retry_at = NULL "
            + "WHERE status = 'QUARANTINED' AND quarantined_at >= :from AND quarantined_at < :to",
            nativeQuery = true)
    int redriveQuarantinedBetween(@Param("from") Instant from, @Param("to") Instant to);

    /**
     * Cuenta la cantidad de mensajes pendientes de publicación (issue #397).
     *
     * @return cantidad de mensajes pendientes
     */
    @Query(value = "SELECT COUNT(*) FROM outbox_messages "
            + "WHERE published_at IS NULL AND status != 'QUARANTINED'", nativeQuery = true)
    long countPending();

    /**
     * Obtiene la fecha de creación del mensaje pendiente más antiguo (issue #397).
     *
     * @return instante de creación del más antiguo, o vacío si no hay pendientes
     */
    @Query(value = "SELECT MIN(created_at) FROM outbox_messages "
            + "WHERE published_at IS NULL AND status != 'QUARANTINED'", nativeQuery = true)
    Optional<Instant> findOldestPendingCreatedAt();

    /**
     * Cuenta la cantidad total de mensajes en cuarentena (issue #397).
     *
     * @return cantidad de mensajes en cuarentena
     */
    @Query(value = "SELECT COUNT(*) FROM outbox_messages WHERE status = 'QUARANTINED'", nativeQuery = true)
    long countQuarantined();

    /**
     * Cuenta los mensajes pendientes con un reintento programado tras un fallo transitorio
     * (issue #563); siguen contando como pendientes.
     *
     * @return cantidad de mensajes pendientes con {@code next_retry_at}
     */
    @Query(value = "SELECT COUNT(*) FROM outbox_messages "
            + "WHERE published_at IS NULL AND status != 'QUARANTINED' AND next_retry_at IS NOT NULL",
            nativeQuery = true)
    long countRetrying();
}
