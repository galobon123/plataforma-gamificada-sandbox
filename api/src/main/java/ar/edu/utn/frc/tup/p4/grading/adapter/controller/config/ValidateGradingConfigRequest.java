package ar.edu.utn.frc.tup.p4.grading.adapter.controller.config;

import ar.edu.utn.frc.tup.p4.grading.usecase.ValidateGradingConfig;
import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * Body of {@code POST /grading/config/validate}: the full draft YAML.
 *
 * @param gradingConfig the draft {@code grading.yml}, at most 262144 characters
 */
// @Size counts characters; the use case checks the same cap in UTF-8 bytes.
public record ValidateGradingConfigRequest(
        @NotBlank
        @Size(max = ValidateGradingConfig.MAX_GRADING_CONFIG_BYTES)
        @JsonProperty("grading_config")
        String gradingConfig) {
}
