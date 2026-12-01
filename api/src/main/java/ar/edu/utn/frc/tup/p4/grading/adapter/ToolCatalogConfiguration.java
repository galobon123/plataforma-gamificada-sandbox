package ar.edu.utn.frc.tup.p4.grading.adapter;

import ar.edu.utn.frc.tup.p4.grading.domain.tool.InMemoryToolCatalog;
import ar.edu.utn.frc.tup.p4.grading.domain.tool.PredefinedTool;
import ar.edu.utn.frc.tup.p4.grading.domain.tool.ToolCatalog;
import ar.edu.utn.frc.tup.p4.grading.domain.tool.ToolParameter;
import ar.edu.utn.frc.tup.p4.grading.domain.tool.ToolParameterType;
import ar.edu.utn.frc.tup.p4.grading.usecase.tool.ValidateToolUseCase;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.List;

/**
 * Spring configuration that provides the predefined tools catalog and related use cases (HU-12.3-T4).
 *
 * <p>The catalog is static and owned by the Sandbox. It is never read from the database.
 * Tool descriptions and parameter names are in plain Spanish so students and teachers can read
 * them without knowing sandbox internals.
 */
@Configuration
public class ToolCatalogConfiguration {

    // PMD "Clases sobrecargadas" parameters (D60, D61):
    // max_methods: 1..1000, default 20 (TooManyMethods maxmethods)
    // max_class_lines: 1..100000, default 300 (ExcessiveClassLength XPath rule)

    /** Minimum value for max_methods (D61). */
    private static final long MAX_METHODS_MIN = 1L;
    /** Maximum value for max_methods (D61). */
    private static final long MAX_METHODS_MAX = 1000L;
    /** Default value for max_methods (D61). */
    private static final long MAX_METHODS_DEFAULT = 20L;

    /** Minimum value for max_class_lines (D61). */
    private static final long MAX_CLASS_LINES_MIN = 1L;
    /** Maximum value for max_class_lines (D61). */
    private static final long MAX_CLASS_LINES_MAX = 100_000L;
    /** Default value for max_class_lines (D61). */
    private static final long MAX_CLASS_LINES_DEFAULT = 300L;

    /**
     * Provides the predefined tools catalog pre-populated with all Sandbox tools.
     *
     * @return immutable, thread-safe in-memory tool catalog
     */
    @Bean
    public ToolCatalog toolCatalog() {
        final ToolParameter maxMethods = new ToolParameter(
                "max_methods",
                "Límite de métodos",
                ToolParameterType.INTEGER,
                "Cantidad máxima de métodos permitidos por clase",
                MAX_METHODS_MIN, MAX_METHODS_MAX, MAX_METHODS_DEFAULT);

        final ToolParameter maxClassLines = new ToolParameter(
                "max_class_lines",
                "Límite de líneas de clase",
                ToolParameterType.INTEGER,
                "Cantidad máxima de líneas de código permitidas en el cuerpo de una clase",
                MAX_CLASS_LINES_MIN, MAX_CLASS_LINES_MAX, MAX_CLASS_LINES_DEFAULT);

        final PredefinedTool pmd = new PredefinedTool(
                "pmd",
                "2.0.0",
                "Clases sobrecargadas",
                "Evalúa si las clases tienen demasiadas responsabilidades midiendo"
                        + " la cantidad de métodos y líneas de código.",
                List.of("java"),
                List.of(maxMethods, maxClassLines));

        return new InMemoryToolCatalog(List.of(pmd));
    }

    /**
     * Provides the tool validation use case backed by the predefined catalog.
     *
     * @param catalog the predefined tools catalog
     * @return the validation use case
     */
    @Bean
    public ValidateToolUseCase validateToolUseCase(final ToolCatalog catalog) {
        return new ValidateToolUseCase(catalog);
    }
}
