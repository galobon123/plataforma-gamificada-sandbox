package ar.edu.utn.frc.tup.p4.sqlops.adapter;

import ar.edu.utn.frc.tup.p4.agent.run.RunnerContainer;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/** Explicit SQL rollout and worker settings.
 * @param enabled SQL operations enabled
 * @param workerEnabled this process is a SQL worker; public API processes leave this false
 * @param image immutable SQL image
 * @param allowedClients authorized Practical service identities
 * @param concurrency containers per worker process
 * @param capacity global queued plus running cap
 * @param maxAttempts bounded infrastructure attempts per operation
 */
@ConfigurationProperties("app.sql")
public record SqlOperationProperties(
        @DefaultValue("false") boolean enabled,
        @DefaultValue("false") boolean workerEnabled,
        @DefaultValue("") String image,
        List<String> allowedClients,
        @DefaultValue("2") int concurrency,
        @DefaultValue("32") int capacity,
        @DefaultValue("2") int maxAttempts) {
    /** Maximum parallel containers per worker. */
    private static final int MAX_CONCURRENCY = 8;
    /** Global pending work bound. */
    private static final int MAX_CAPACITY = 256;
    /** Infrastructure retry ceiling. */
    private static final int MAX_ATTEMPTS = 3;
    /** Validates before accepting requests or opening a Docker connection. */
    public SqlOperationProperties {
        allowedClients = allowedClients == null ? List.of() : List.copyOf(allowedClients);
        if (concurrency < 1 || concurrency > MAX_CONCURRENCY || capacity < concurrency || capacity > MAX_CAPACITY
                || maxAttempts < 1 || maxAttempts > MAX_ATTEMPTS || workerEnabled && !enabled
                || enabled && (!RunnerContainer.isPinned(image) || allowedClients.isEmpty()
                || allowedClients.stream().anyMatch(String::isBlank))) {
            throw new IllegalArgumentException("SQL activation requires a pinned image, explicit clients and bounded capacity");
        }
    }
}
