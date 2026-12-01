package ar.edu.utn.frc.tup.p4.grading.adapter.controller.tool;

import ar.edu.utn.frc.tup.p4.grading.domain.tool.PredefinedTool;
import ar.edu.utn.frc.tup.p4.grading.domain.tool.ToolParameter;
import ar.edu.utn.frc.tup.p4.grading.domain.tool.ToolParameterType;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

/**
 * Wire response for a single predefined tool (HU-12.3-T4).
 * Field names follow the snake_case convention (D29).
 *
 * @param id                 tool identifier
 * @param version            current version of the tool
 * @param name               short human-readable name in Spanish
 * @param description        plain-language description in Spanish
 * @param supportedLanguages languages the tool can analyse
 * @param parameters         configurable parameters
 */
public record ToolResponse(
        String id,
        String version,
        String name,
        String description,
        @JsonProperty("supported_languages") List<String> supportedLanguages,
        List<ToolParameterResponse> parameters) {

    /**
     * Maps a domain tool to the wire response.
     *
     * @param tool domain tool
     * @return wire response
     */
    public static ToolResponse from(final PredefinedTool tool) {
        return new ToolResponse(
                tool.id(),
                tool.version(),
                tool.name(),
                tool.description(),
                tool.supportedLanguages(),
                tool.parameters().stream().map(ToolParameterResponse::from).toList());
    }

    /**
     * Wire response for a single tool parameter (HU-12.3-T4, D61).
     *
     * @param name         machine-readable parameter name
     * @param displayName  short label for the UI
     * @param type         value type in lowercase (e.g. {@code "integer"})
     * @param description  plain-language description
     * @param min          inclusive lower bound
     * @param max          inclusive upper bound
     * @param defaultValue default value when the caller does not supply this parameter
     */
    public record ToolParameterResponse(
            String name,
            @JsonProperty("display_name") String displayName,
            String type,
            String description,
            long min,
            long max,
            @JsonProperty("default_value") long defaultValue) {

        /**
         * Maps a domain parameter to the wire response.
         *
         * @param param domain parameter
         * @return wire response
         */
        public static ToolParameterResponse from(final ToolParameter param) {
            return new ToolParameterResponse(
                    param.name(),
                    param.displayName(),
                    typeLabel(param.type()),
                    param.description(),
                    param.minValue(),
                    param.maxValue(),
                    param.defaultValue());
        }

        private static String typeLabel(final ToolParameterType type) {
            return switch (type) {
                case INTEGER -> "integer";
            };
        }
    }
}
