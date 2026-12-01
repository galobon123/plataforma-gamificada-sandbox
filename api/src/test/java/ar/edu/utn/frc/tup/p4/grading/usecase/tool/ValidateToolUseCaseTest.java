package ar.edu.utn.frc.tup.p4.grading.usecase.tool;

import ar.edu.utn.frc.tup.p4.grading.domain.tool.InMemoryToolCatalog;
import ar.edu.utn.frc.tup.p4.grading.domain.tool.PredefinedTool;
import ar.edu.utn.frc.tup.p4.grading.domain.tool.ToolCatalog;
import ar.edu.utn.frc.tup.p4.grading.domain.tool.ToolParameter;
import ar.edu.utn.frc.tup.p4.grading.domain.tool.ToolParameterType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class ValidateToolUseCaseTest {

    private ValidateToolUseCase useCase;

    @BeforeEach
    void setUp() {
        final ToolParameter maxMethods = new ToolParameter(
                "max_methods", "Límite de métodos", ToolParameterType.INTEGER,
                "Cantidad máxima de métodos", 1, 1000, 20);
        final ToolParameter maxClassLines = new ToolParameter(
                "max_class_lines", "Límite de líneas de clase", ToolParameterType.INTEGER,
                "Cantidad máxima de líneas de código", 1, 100000, 300);

        final PredefinedTool pmd = new PredefinedTool(
                "pmd", "2.0.0", "Clases sobrecargadas",
                "Evalúa si las clases tienen demasiadas responsabilidades",
                List.of("java"),
                List.of(maxMethods, maxClassLines));

        final ToolCatalog catalog = new InMemoryToolCatalog(List.of(pmd));
        this.useCase = new ValidateToolUseCase(catalog);
    }

    @Test
    @DisplayName("valid tool configuration with defaults returns valid: true")
    void validWithDefaults() {
        final ToolValidationResult result = useCase.validate("pmd", "java", null, null);

        assertThat(result.valid()).isTrue();
        assertThat(result.errors()).isEmpty();
    }

    @Test
    @DisplayName("valid tool configuration with explicit valid parameters and version returns valid: true")
    void validWithExplicitParameters() {
        final ToolValidationResult result = useCase.validate(
                "pmd", "java", "2.0.0",
                Map.of("max_methods", 25, "max_class_lines", 400));

        assertThat(result.valid()).isTrue();
        assertThat(result.errors()).isEmpty();
    }

    @Test
    @DisplayName("unknown tool returns valid: false with descriptive error")
    void unknownTool() {
        final ToolValidationResult result = useCase.validate("unknown_tool", "java", null, null);

        assertThat(result.valid()).isFalse();
        assertThat(result.errors()).containsExactly("La herramienta 'unknown_tool' no existe en el catálogo.");
    }

    @Test
    @DisplayName("unsupported language returns valid: false with descriptive error")
    void unsupportedLanguage() {
        final ToolValidationResult result = useCase.validate("pmd", "python", null, null);

        assertThat(result.valid()).isFalse();
        assertThat(result.errors()).containsExactly("La herramienta 'pmd' no aplica al lenguaje 'python'.");
    }

    @Test
    @DisplayName("unsupported version adds error message")
    void unsupportedVersion() {
        final ToolValidationResult result = useCase.validate("pmd", "java", "1.0.0", null);

        assertThat(result.valid()).isFalse();
        assertThat(result.errors()).containsExactly(
                "Versión '1.0.0' no soportada para la herramienta 'pmd'. Versión disponible: 2.0.0.");
    }

    @Test
    @DisplayName("unknown parameter reports error")
    void unknownParameter() {
        final ToolValidationResult result = useCase.validate(
                "pmd", "java", null, Map.of("unrecognized_param", 10));

        assertThat(result.valid()).isFalse();
        assertThat(result.errors()).containsExactly(
                "El parámetro 'unrecognized_param' no existe en la herramienta 'pmd'.");
    }

    @Test
    @DisplayName("non-numeric parameter reports error")
    void nonNumericParameter() {
        final ToolValidationResult result = useCase.validate(
                "pmd", "java", null, Map.of("max_methods", "invalid"));

        assertThat(result.valid()).isFalse();
        assertThat(result.errors()).containsExactly(
                "El parámetro 'max_methods' debe ser un número entero.");
    }

    @Test
    @DisplayName("parameter below minimum reports error")
    void parameterBelowMin() {
        final ToolValidationResult result = useCase.validate(
                "pmd", "java", null, Map.of("max_methods", 0));

        assertThat(result.valid()).isFalse();
        assertThat(result.errors()).containsExactly(
                "El parámetro 'max_methods' debe estar entre 1 y 1000.");
    }

    @Test
    @DisplayName("parameter above maximum reports error")
    void parameterAboveMax() {
        final ToolValidationResult result = useCase.validate(
                "pmd", "java", null, Map.of("max_class_lines", 200000));

        assertThat(result.valid()).isFalse();
        assertThat(result.errors()).containsExactly(
                "El parámetro 'max_class_lines' debe estar entre 1 y 100000.");
    }

    @Test
    @DisplayName("multiple parameter violations are all collected")
    void multipleParameterViolations() {
        final ToolValidationResult result = useCase.validate(
                "pmd", "java", null,
                Map.of("max_methods", 0, "max_class_lines", 200000));

        assertThat(result.valid()).isFalse();
        assertThat(result.errors()).contains(
                "El parámetro 'max_methods' debe estar entre 1 y 1000.",
                "El parámetro 'max_class_lines' debe estar entre 1 y 100000.");
    }

    @Test
    @DisplayName("decimal number for integer parameter reports error")
    void decimalNumberForIntegerParameter() {
        final ToolValidationResult result = useCase.validate(
                "pmd", "java", null, Map.of("max_methods", 12.5));

        assertThat(result.valid()).isFalse();
        assertThat(result.errors()).containsExactly(
                "El parámetro 'max_methods' debe ser un número entero.");
    }
}
