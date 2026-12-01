package ar.edu.utn.frc.tup.p4.sqlops.usecase;

import ar.edu.utn.frc.tup.p4.sqlcontract.SqlJson;
import ar.edu.utn.frc.tup.p4.sqlcontract.SqlOperationInput;
import ar.edu.utn.frc.tup.p4.sqlops.domain.SqlOperationException;
import ar.edu.utn.frc.tup.p4.sqlops.domain.SqlOperationStore;
import ar.edu.utn.frc.tup.p4.sqlops.domain.SqlWorkRecord;
import java.time.Instant;
import java.util.UUID;

/** Ownership, admission and immutable operation identities, without executing SQL. */
public final class SqlOperationService {
    /** A missed worker heartbeat expires capability. */
    private static final int HEARTBEAT_TTL_SECONDS = 15;
    /** Durable operation port. */
    private final SqlOperationStore store;
    /** Global admission capacity. */
    private final int capacity;
    /** Pinned deployment image. */
    private final String image;
    /** Rollout gate. */
    private final boolean enabled;

    /** Configures the use case.
     * @param persistence durable port
     * @param maxOutstanding queue plus running cap
     * @param runnerImage pinned image
     * @param isEnabled explicit rollout gate
     */
    public SqlOperationService(SqlOperationStore persistence, int maxOutstanding, String runnerImage, boolean isEnabled) {
        store = persistence;
        capacity = maxOutstanding;
        image = runnerImage;
        enabled = isEnabled;
    }

    /** Admits one immutable request; a retry never changes its material.
     * @param owner authenticated service
     * @param input immutable input
     * @return durable operation
     */
    public SqlWorkRecord create(String owner, SqlOperationInput input) {
        if (SqlJson.MAPPER.writeValueAsBytes(input).length > SqlJson.MAX_INPUT_BYTES) {
            throw new SqlOperationException(SqlOperationException.Code.BAD_INPUT);
        }
        // Existing evidence remains readable while the capability is disabled or offline.
        var existing = store.find(input.operationId());
        if (existing.isPresent()) {
            return store.admit(owner, input, image, capacity);
        }
        if (!available()) {
            throw new SqlOperationException(SqlOperationException.Code.UNAVAILABLE);
        }
        return store.admit(owner, input, image, capacity);
    }

    /** Reads an operation without disclosing another service's work.
     * @param owner authenticated service
     * @param id operation
     * @return owned work
     */
    public SqlWorkRecord get(String owner, UUID id) {
        SqlWorkRecord work = store.find(id).orElseThrow(() -> new SqlOperationException(SqlOperationException.Code.NOT_FOUND));
        if (!owner.equals(work.owner())) {
            throw new SqlOperationException(SqlOperationException.Code.NOT_FOUND);
        }
        return work;
    }

    /** Cancels only owned work.
     * @param owner authenticated service
     * @param id operation
     */
    public void cancel(String owner, UUID id) {
        get(owner, id);
        store.cancel(id);
    }

    /** Cancels previews only; official work is never selected by this operation.
     * @param owner authenticated service
     * @param context authoritative attempt/version
     */
    public void cancelVisible(String owner, String context) {
        if (context == null || context.isBlank() || context.length() > SqlJson.MAX_CONTEXT_CHARS) {
            throw new SqlOperationException(SqlOperationException.Code.BAD_INPUT);
        }
        store.cancelVisible(owner, context);
    }

    /** Retries only an owned, failed/cancelled operation and preserves its material.
     * @param owner authenticated service
     * @param id operation
     */
    public void retry(String owner, UUID id) {
        get(owner, id);
        if (!available()) {
            throw new SqlOperationException(SqlOperationException.Code.UNAVAILABLE);
        }
        store.retry(id, capacity);
    }

    /** @return live version-compatible worker capability, without network calls */
    public boolean available() {
        return enabled && store.available(image, Instant.now().minusSeconds(HEARTBEAT_TTL_SECONDS));
    }
}
