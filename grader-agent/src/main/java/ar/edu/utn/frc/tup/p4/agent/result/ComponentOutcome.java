package ar.edu.utn.frc.tup.p4.agent.result;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.Objects;

/**
 * One component's own outcome inside a merged schema-version 3 result.
 *
 * @param componentId the component, from the manifest
 * @param status      how that component's own run ended
 * @param compilation whether that component's own code compiled
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ComponentOutcome(String componentId, JobStatus status, Compilation compilation) {

    /** Every field is required: a component outcome is never partial. */
    public ComponentOutcome {
        Objects.requireNonNull(componentId, "componentId");
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(compilation, "compilation");
    }
}
