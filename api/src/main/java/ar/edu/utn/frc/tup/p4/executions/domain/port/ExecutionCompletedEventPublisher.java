package ar.edu.utn.frc.tup.p4.executions.domain.port;

import ar.edu.utn.frc.tup.p4.executions.domain.PublishOutcome;

/** Publishes {@code ExecutionCompleted} with durable organization and correlation context. */
public interface ExecutionCompletedEventPublisher {

    /**
     * Publishes the serialized platform envelope and its durable organization and correlation headers.
     *
     * @param executionId execution identifier and Kafka key
     * @param payloadJson serialized platform event envelope
     * @param organizationId owning organization identifier
     * @param traceparent W3C trace context, if present in the outbox row
     * @param requestId request correlation identifier, if present in the outbox row
     * @return the broker publication outcome
     */
    PublishOutcome publishAndConfirm(String executionId, String payloadJson, String organizationId,
                                     String traceparent, String requestId);
}
