package ar.edu.utn.frc.tup.p4.grading.adapter.controller.config;

import ar.edu.utn.frc.tup.p4.grading.usecase.ValidateGradingConfig;
import java.util.List;

/**
 * 200 body of {@code POST /grading/config/validate}.
 *
 * @param valid always true: an invalid draft is a 422 problem
 * @param warnings keys accepted but ignored by the Sandbox
 */
public record ValidateGradingConfigResponse(boolean valid, List<WarningResponse> warnings) {

    /**
     * @param useCaseWarnings the warnings of the use case
     * @return the response of a valid draft
     */
    public static ValidateGradingConfigResponse valid(final List<ValidateGradingConfig.Warning> useCaseWarnings) {
        return new ValidateGradingConfigResponse(true, useCaseWarnings.stream()
                .map(warning -> new WarningResponse(warning.field(), warning.code()))
                .toList());
    }

    /**
     * @param field the key of the {@code grading.yml}
     * @param code the stable warning code
     */
    public record WarningResponse(String field, String code) {
    }
}
