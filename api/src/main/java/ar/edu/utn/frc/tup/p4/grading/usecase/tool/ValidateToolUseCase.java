package ar.edu.utn.frc.tup.p4.grading.usecase.tool;

import ar.edu.utn.frc.tup.p4.grading.domain.tool.PredefinedTool;
import ar.edu.utn.frc.tup.p4.grading.domain.tool.ToolCatalog;
import ar.edu.utn.frc.tup.p4.grading.domain.tool.ToolParameter;
import ar.edu.utn.frc.tup.p4.grading.domain.tool.ToolParameterType;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Validates a tool configuration without running anything or consuming quota (HU-12.3-T4, D56).
 * <p>
 * Checks (in order, short-circuit on first category failure):
 * <ol>
 *   <li>Tool exists in the catalog.</li>
 *   <li>Language is supported by the tool.</li>
 *   <li>Version matches (when provided).</li>
 *   <li>Each supplied parameter is known, has the right type and is within its declared range.</li>
 * </ol>
 */
public final class ValidateToolUseCase {

    /** Prefix for parameter error messages to satisfy duplicate literals rule. */
    private static final String PARAMETER_PREFIX = "El parámetro '";

    /** The predefined tools catalog. */
    private final ToolCatalog catalog;

    /**
     * @param toolCatalog the predefined tools catalog
     */
    public ValidateToolUseCase(final ToolCatalog toolCatalog) {
        this.catalog = Objects.requireNonNull(toolCatalog, "toolCatalog");
    }

    /**
     * Validates the combination of tool, language, version and parameters.
     *
     * @param toolId     tool identifier (e.g. {@code "pmd"})
     * @param language   submission language (e.g. {@code "java"})
     * @param version    expected version, nullable; skipped when null or blank
     * @param parameters parameter key-value pairs from the request; null treated as empty
     * @return the validation result with all applicable error messages
     */
    public ToolValidationResult validate(final String toolId, final String language,
                                         final String version, final Map<String, Object> parameters) {
        final Optional<PredefinedTool> found = catalog.findById(toolId);
        if (found.isEmpty()) {
            return ToolValidationResult.fail(
                    List.of("La herramienta '" + toolId + "' no existe en el catálogo."));
        }
        final PredefinedTool tool = found.get();

        if (!tool.supportsLanguage(language)) {
            return ToolValidationResult.fail(
                    List.of("La herramienta '" + toolId + "' no aplica al lenguaje '" + language + "'."));
        }

        final List<String> errors = new ArrayList<>();

        if (version != null && !version.isBlank() && !version.equals(tool.version())) {
            errors.add("Versión '" + version + "' no soportada para la herramienta '" + toolId
                    + "'. Versión disponible: " + tool.version() + ".");
        }

        if (parameters != null) {
            validateParameters(tool, parameters, errors);
        }

        return errors.isEmpty() ? ToolValidationResult.ok() : ToolValidationResult.fail(errors);
    }

    private void validateParameters(final PredefinedTool tool, final Map<String, Object> parameters,
                                    final List<String> errors) {
        for (final Map.Entry<String, Object> entry : parameters.entrySet()) {
            final String paramName = entry.getKey();
            final Object value = entry.getValue();
            final ToolParameter spec = tool.findParameter(paramName);
            if (spec == null) {
                errors.add(PARAMETER_PREFIX + paramName + "' no existe en la herramienta '" + tool.id() + "'.");
                continue;
            }
            if (spec.type() == ToolParameterType.INTEGER) {
                validateIntegerParameter(spec, paramName, value, errors);
            }
        }
    }

    private static void validateIntegerParameter(final ToolParameter spec, final String paramName,
                                                  final Object value, final List<String> errors) {
        if (!(value instanceof Number)) {
            errors.add(PARAMETER_PREFIX + paramName + "' debe ser un número entero.");
            return;
        }
        final Number number = (Number) value;
        if (Double.compare(number.doubleValue(), (double) number.longValue()) != 0) {
            errors.add(PARAMETER_PREFIX + paramName + "' debe ser un número entero.");
            return;
        }
        final long longValue = number.longValue();
        if (longValue < spec.minValue() || longValue > spec.maxValue()) {
            errors.add(PARAMETER_PREFIX + paramName + "' debe estar entre "
                    + spec.minValue() + " y " + spec.maxValue() + ".");
        }
    }
}
