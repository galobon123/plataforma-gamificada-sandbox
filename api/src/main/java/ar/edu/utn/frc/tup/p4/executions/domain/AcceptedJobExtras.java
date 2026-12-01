package ar.edu.utn.frc.tup.p4.executions.domain;

import java.util.Map;
import java.util.Objects;

/**
 * The optional inputs of a request that are stored next to the job when it is accepted.
 *
 * @param evaluationRef reference of the run on the submission, {@code null} when none
 * @param publication Practical publication the request grades, {@code null} when none
 * @param componentStacks stack id by component id of Practical's frozen composition; empty when none
 */
public record AcceptedJobExtras(String evaluationRef, PublicationIdentity publication,
                                Map<String, String> componentStacks) {

    /** Keeps an immutable copy of the stacks. */
    public AcceptedJobExtras {
        componentStacks = Map.copyOf(Objects.requireNonNull(componentStacks, "componentStacks"));
    }
}
