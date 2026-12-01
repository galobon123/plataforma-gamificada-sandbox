package ar.edu.utn.frc.tup.p4.agent.result;

import java.util.Objects;

/**
 * One selected component's own result, the input {@link PerComponentResults#merge} fuses.
 *
 * @param componentId the component, from the manifest
 * @param result      that component's own container result
 */
public record ComponentRun(String componentId, AgentResult result) {

    /** Both fields are required. */
    public ComponentRun {
        Objects.requireNonNull(componentId, "componentId");
        Objects.requireNonNull(result, "result");
    }
}
