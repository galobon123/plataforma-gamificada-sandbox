package ar.edu.utn.frc.tup.p4.grading.domain.tool;

/**
 * A configurable parameter of a predefined tool (HU-12.3-T4, D61).
 * All fields are plain-language and student-safe: no mention of sandbox, images or rulesets.
 *
 * @param name         machine-readable identifier (e.g. {@code max_methods})
 * @param displayName  short label for the UI (e.g. {@code "Límite de métodos"})
 * @param type         value type
 * @param description  one-line plain-language explanation of what the parameter controls
 * @param minValue     inclusive lower bound (for INTEGER parameters)
 * @param maxValue     inclusive upper bound (for INTEGER parameters)
 * @param defaultValue the value used when the caller does not supply this parameter
 */
public record ToolParameter(
        String name,
        String displayName,
        ToolParameterType type,
        String description,
        long minValue,
        long maxValue,
        long defaultValue) {
}
