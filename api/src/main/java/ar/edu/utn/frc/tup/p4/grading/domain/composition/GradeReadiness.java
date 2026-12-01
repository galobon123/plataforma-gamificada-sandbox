package ar.edu.utn.frc.tup.p4.grading.domain.composition;

import java.util.List;
import java.util.Objects;

/**
 * Whether a result may be scored, decided per graded component.
 *
 * @param reason why it may not, the reason of the first component that is not ready; null when it can be graded
 * @param components the outcome of every graded component, in declaration order
 */
public record GradeReadiness(NotGradableReason reason, List<ComponentReadiness> components) {

    /**
     * Rejects null components and keeps an immutable copy.
     */
    public GradeReadiness {
        components = List.copyOf(Objects.requireNonNull(components, "components must not be null"));
    }

    /**
     * Readiness without per-component detail.
     *
     * @param notGradable why it may not be scored, null when it can be graded
     */
    public GradeReadiness(final NotGradableReason notGradable) {
        this(notGradable, List.of());
    }

    /**
     * Builds the readiness of a result from the outcome of each graded component.
     *
     * @param components the outcome of every graded component, in declaration order
     * @return gradable only when every component is ready
     */
    public static GradeReadiness of(final List<ComponentReadiness> components) {
        final NotGradableReason first = components.stream()
                .filter(c -> !c.ready())
                .map(ComponentReadiness::reason)
                .findFirst()
                .orElse(null);
        return new GradeReadiness(first, components);
    }

    /**
     * @return whether the result may go on to scoring
     */
    public boolean gradable() {
        return reason == null;
    }

    /**
     * @return the graded components that are not ready, in declaration order
     */
    public List<ComponentReadiness> notReady() {
        return components.stream().filter(c -> !c.ready()).toList();
    }
}
