package ar.edu.utn.frc.tup.p4.grading.domain.composition;

import java.util.Objects;

/**
 * Whether the execution evidence of one graded component is complete enough to grade.
 *
 * @param componentId the graded component
 * @param reason why it is not ready, null when it is
 */
public record ComponentReadiness(String componentId, NotGradableReason reason) {

    /**
     * Rejects a null component id.
     */
    public ComponentReadiness {
        Objects.requireNonNull(componentId, "componentId must not be null");
    }

    /**
     * @return whether the component can be graded
     */
    public boolean ready() {
        return reason == null;
    }
}
