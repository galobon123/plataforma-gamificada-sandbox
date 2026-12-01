package ar.edu.utn.frc.tup.p4.sqlops.domain;

import ar.edu.utn.frc.tup.p4.sqlcontract.SqlOperationInput;
import ar.edu.utn.frc.tup.p4.sqlcontract.SqlOperationResult;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import java.util.Set;

/** Atomic durable operations shared by API and worker processes. */
public interface SqlOperationStore {
    /** Admits work under the global queue lock, or returns its identical existing operation.
     * @param owner service identity
     * @param input immutable material
     * @param image pinned image
     * @param capacity global outstanding-work cap
     * @return durable operation
     */
    SqlWorkRecord admit(String owner, SqlOperationInput input, String image, int capacity);

    /** Reads work; the use case checks ownership.
     * @param id operation identity
     * @return stored work
     */
    Optional<SqlWorkRecord> find(UUID id);

    /** Claims queued work with a fresh fencing token.
     * @param lease new fencing token
     * @param expiresAt lease deadline
     * @param image worker's immutable image
     * @param excluded identities still running locally
     * @return claimed work, empty after a race or an empty queue
     */
    Optional<SqlWorkRecord> claim(UUID lease, Instant expiresAt, String image, Set<UUID> excluded);

    /** Claims when this process has no active identities.
     * @param lease new fencing token
     * @param expiresAt lease deadline
     * @param image worker image
     * @return claimed work
     */
    default Optional<SqlWorkRecord> claim(UUID lease, Instant expiresAt, String image) {
        return claim(lease, expiresAt, image, Set.of());
    }

    /** Whether a lease still owns running work; reads no private material, unlike {@link #find(UUID)}.
     * @param id operation
     * @param lease fencing token
     * @return true while the operation is RUNNING under exactly this lease
     */
    boolean holds(UUID id, UUID lease);

    /** Commits only the current worker's complete result.
     * @param id operation
     * @param lease fencing token
     * @param result correlated evidence
     * @return whether the transition won
     */
    boolean complete(UUID id, UUID lease, SqlOperationResult result);

    /** Records an infrastructure failure and requeues within the retry budget.
     * @param id operation
     * @param lease fencing token
     * @param maxAttempts retry bound
     */
    void fail(UUID id, UUID lease, int maxAttempts);

    /** Gives interrupted work back to the queue without counting the interrupted attempt: a shutdown or a
     * cancellation is not an infrastructure failure. Fenced by the lease like {@link #fail(UUID, UUID, int)}.
     * @param id operation
     * @param lease fencing token
     */
    void release(UUID id, UUID lease);

    /** Cancels unfinished work.
     * @param id operation
     */
    void cancel(UUID id);

    /** Cancels only visible work in an authoritative attempt/version context.
     * @param owner service owner
     * @param context immutable attempt/version context
     */
    void cancelVisible(String owner, String context);

    /** Explicit owner retry, never modifying a completed report.
     * @param id operation
     * @param capacity outstanding work limit
     */
    void retry(UUID id, int capacity);

    /** Recovers expired workers while fencing their late results.
     * @param now current time
     * @param maxAttempts retry bound
     */
    void recover(Instant now, int maxAttempts);

    /** Records a live worker's versioned capability.
     * @param worker process identity
     * @param image immutable image
     * @param now heartbeat time
     */
    void heartbeat(UUID worker, String image, Instant now);

    /** Withdraws a stopping worker's capability at once instead of waiting for the heartbeat TTL.
     * @param worker process identity
     */
    void retire(UUID worker);

    /** Forgets the heartbeats of workers that stopped without retiring (a crash, an OOM kill, a lost node);
     * each process start writes a new row, so without this the table grows with every unclean stop.
     * @param before heartbeats last seen earlier than this are deleted
     * @return deleted heartbeats
     */
    int prune(Instant before);

    /** Counts durable queue states without reading private material.
     * @param state requested lifecycle state
     * @return operations in that state
     */
    long count(SqlWorkRecord.State state);

    /** Admission time of the oldest operation still waiting for a worker, without reading private material.
     * @return the oldest QUEUED admission, empty when nothing waits
     */
    Optional<Instant> oldestQueued();
    /** Whether a worker for this exact image was seen recently.
     * @param image required image
     * @param since oldest accepted heartbeat
     * @return live capability
     */
    boolean available(String image, Instant since);
}
