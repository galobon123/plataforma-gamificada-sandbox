package ar.edu.utn.frc.tup.p4.grading.adapter.controller.tool;

import com.fasterxml.jackson.annotation.JsonAlias;

import java.util.Map;

/**
 * Wire request for the tool validation endpoint (HU-12.3-T4, D56).
 * The field names follow snake_case (D29); both {@code tool} and {@code tool_id} are accepted.
 *
 * @param tool       tool identifier (primary field name; also mapped from {@code tool_id})
 * @param language   submission language (e.g. {@code "java"})
 * @param version    expected version; optional, null means "any"
 * @param parameters parameter key-value pairs; optional, null means "use defaults"
 */
public record ValidateToolRequest(
        @JsonAlias("tool_id") String tool,
        String language,
        String version,
        Map<String, Object> parameters) {
}
