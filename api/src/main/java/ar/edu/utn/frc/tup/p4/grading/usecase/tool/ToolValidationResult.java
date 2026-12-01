package ar.edu.utn.frc.tup.p4.grading.usecase.tool;

import java.util.List;

/**
 * The result of a dry tool validation (HU-12.3-T4, D56).
 * {@code valid} is true when all checks pass; {@code errors} is empty in that case.
 *
 * @param valid  true when the configuration is valid
 * @param errors one message per violated constraint, empty when valid
 */
public record ToolValidationResult(boolean valid, List<String> errors) {

    /** Returns a passing result with no errors. */
    public static ToolValidationResult ok() {
        return new ToolValidationResult(true, List.of());
    }

    /** Returns a failing result with the given messages. */
    public static ToolValidationResult fail(final List<String> errors) {
        return new ToolValidationResult(false, List.copyOf(errors));
    }
}
