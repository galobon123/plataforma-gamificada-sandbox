package ar.edu.utn.frc.tup.p4.executions.domain;

import java.util.Objects;
import java.util.UUID;

/**
 * Context used when an execution was accepted (#1778).
 *
 * @param idempotencyKey the Idempotency-Key used to accept
 * @param profileId chosen profile
 * @param studentId student id
 * @param courseId course id
 * @param organizationId owning organization
 * @param traceparent W3C trace context captured at admission
 * @param requestId request correlation id captured at admission
 */
public record ExecutionIdentity(String idempotencyKey, String profileId, String studentId, String courseId,
                                 UUID organizationId, String traceparent, String requestId) {
    /** Rejects identities without an owning organization. */
    public ExecutionIdentity {
        Objects.requireNonNull(organizationId, "organizationId");
    }
}
