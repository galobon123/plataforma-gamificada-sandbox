package ar.edu.utn.frc.tup.p4.grading.adapter.controller.tool;

import java.util.List;

/**
 * Wire response for {@code POST /grading/tools/validate} (HU-12.3-T4, D56).
 *
 * @param valid  true when the tool configuration passes all checks
 * @param errors one message per violated constraint; empty when valid
 */
public record ValidateToolResponse(boolean valid, List<String> errors) {

    /**
     * Builds the wire response from the domain validation result.
     *
     * @param valid  validation outcome
     * @param errors error messages
     * @return the wire response
     */
    public static ValidateToolResponse of(final boolean valid, final List<String> errors) {
        return new ValidateToolResponse(valid, List.copyOf(errors));
    }
}
