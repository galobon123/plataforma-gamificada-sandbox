package ar.edu.utn.frc.tup.p4.grading.domain.tool;

import java.util.List;

/**
 * A predefined analysis tool known to the Sandbox (HU-12.3-T4, D58).
 * All fields are plain-language and student-safe: no mention of sandbox internals,
 * images, digests or rulesets.
 *
 * @param id                  stable machine-readable identifier (e.g. {@code "pmd"})
 * @param version             current version string reported by the image (e.g. {@code "2.0.0"})
 * @param name                short human-readable name (e.g. {@code "Clases sobrecargadas"})
 * @param description         one-paragraph plain-language explanation of what the tool measures
 * @param supportedLanguages  programming languages the tool can analyse (e.g. {@code ["java"]})
 * @param parameters          configurable parameters in declaration order
 */
public record PredefinedTool(
        String id,
        String version,
        String name,
        String description,
        List<String> supportedLanguages,
        List<ToolParameter> parameters) {

    /** Defensive copy and validation so the record is truly immutable. */
    public PredefinedTool {
        java.util.Objects.requireNonNull(id, "id");
        if (id.isBlank()) {
            throw new IllegalArgumentException("id must not be blank");
        }
        java.util.Objects.requireNonNull(version, "version");
        java.util.Objects.requireNonNull(name, "name");
        java.util.Objects.requireNonNull(description, "description");
        if (supportedLanguages == null || supportedLanguages.isEmpty()) {
            throw new IllegalArgumentException("supportedLanguages must not be empty");
        }
        java.util.Objects.requireNonNull(parameters, "parameters");
        supportedLanguages = List.copyOf(supportedLanguages);
        parameters = List.copyOf(parameters);
    }

    /**
     * Returns true when this tool can analyse the given language.
     *
     * @param language the language identifier to check (case-insensitive)
     * @return true if the language is supported
     */
    public boolean supportsLanguage(final String language) {
        if (language == null || language.isBlank()) {
            return false;
        }
        return supportedLanguages.stream().anyMatch(l -> l.equalsIgnoreCase(language));
    }

    /**
     * Returns the parameter with the given name, or null if not found.
     *
     * @param paramName parameter name
     * @return the parameter or null
     */
    public ToolParameter findParameter(final String paramName) {
        return parameters.stream()
                .filter(p -> p.name().equals(paramName))
                .findFirst()
                .orElse(null);
    }
}
