package ar.edu.utn.frc.tup.p4.grading.usecase;

import ar.edu.utn.frc.tup.p4.grading.domain.composition.InvalidCompositionPlanException;
import ar.edu.utn.frc.tup.p4.grading.domain.composition.PlanViolation;

import com.fasterxml.jackson.databind.JsonNode;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Who decides the stack of a component: the dispatch ({@code component_stacks} of the execution request, Practical's
 * frozen composition). A {@code stack_id} in {@code tests/composition-evaluation.json} is only compared with it.
 */
final class ComponentStackAuthority {

    private ComponentStackAuthority() {
        // Utility class
    }

    /**
     * The dispatch ids must belong to the six of the contract (never a console fallback) and to a declared
     * component; every stack the evaluation file repeats must be exactly the dispatch one.
     *
     * @param declared the component ids of the composition
     * @param components the {@code components} node of the evaluation file
     * @param dispatch stack id by component id, as the dispatch declared them
     * @return the stack id by component id that decides
     * @throws InvalidCompositionPlanException when a stack is unknown, undeclared or disagrees with the evaluation
     */
    static Map<String, String> decide(final List<String> declared, final JsonNode components,
                                      final Map<String, String> dispatch) {
        for (final Map.Entry<String, String> entry : dispatch.entrySet()) {
            if (WebStackCatalog.contract().find(entry.getValue()).isEmpty()) {
                throw new InvalidCompositionPlanException(PlanViolation.STACK_UNKNOWN);
            }
            if (!declared.contains(entry.getKey())) {
                throw new InvalidCompositionPlanException(PlanViolation.STACK_DISPATCH_MISMATCH);
            }
        }
        for (final Map.Entry<String, String> entry : evaluationStacks(components).entrySet()) {
            if (!entry.getValue().equals(dispatch.get(entry.getKey()))) {
                throw new InvalidCompositionPlanException(PlanViolation.STACK_DISPATCH_MISMATCH);
            }
        }
        return new LinkedHashMap<>(dispatch);
    }

    // Optional key of a component in the evaluation file: only read to be compared with the dispatch, never to
    // decide. A value that is not a string is an invalid file; an id outside the contract is refused.
    private static Map<String, String> evaluationStacks(final JsonNode components) {
        final Map<String, String> stacks = new LinkedHashMap<>();
        for (final JsonNode component : components) {
            final JsonNode stack = component.path("stack_id");
            if (stack.isMissingNode()) {
                continue;
            }
            if (!stack.isTextual()) {
                throw new InvalidCompositionPlanException(PlanViolation.EVALUATION_INVALID);
            }
            if (WebStackCatalog.contract().find(stack.textValue()).isEmpty()) {
                throw new InvalidCompositionPlanException(PlanViolation.STACK_UNKNOWN);
            }
            stacks.put(component.path("component_id").textValue(), stack.textValue());
        }
        return stacks;
    }
}
