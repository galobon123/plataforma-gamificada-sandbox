package ar.edu.utn.frc.tup.p4.grading.domain.tool;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PredefinedToolTest {

    private static final ToolParameter PARAM1 = new ToolParameter(
            "max_methods", "Límite de métodos", ToolParameterType.INTEGER,
            "Cantidad máxima de métodos", 1, 1000, 20);

    @Test
    @DisplayName("PredefinedTool exposes its configured fields correctly")
    void exposesFieldsCorrectly() {
        final PredefinedTool tool = new PredefinedTool(
                "pmd", "2.0.0", "Clases sobrecargadas", "Descripción",
                List.of("java"), List.of(PARAM1));

        assertThat(tool.id()).isEqualTo("pmd");
        assertThat(tool.version()).isEqualTo("2.0.0");
        assertThat(tool.name()).isEqualTo("Clases sobrecargadas");
        assertThat(tool.description()).isEqualTo("Descripción");
        assertThat(tool.supportedLanguages()).containsExactly("java");
        assertThat(tool.parameters()).containsExactly(PARAM1);
    }

    @Test
    @DisplayName("PredefinedTool rejects invalid arguments in constructor")
    void rejectsInvalidArguments() {
        assertThatThrownBy(() -> new PredefinedTool(null, "1.0", "Name", "Desc", List.of("java"), List.of()))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new PredefinedTool("   ", "1.0", "Name", "Desc", List.of("java"), List.of()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new PredefinedTool("id", "1.0", "Name", "Desc", List.of(), List.of()))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("PredefinedTool guarantees list immutability")
    void guaranteesImmutability() {
        final List<String> languages = new ArrayList<>(List.of("java"));
        final List<ToolParameter> params = new ArrayList<>(List.of(PARAM1));

        final PredefinedTool tool = new PredefinedTool(
                "pmd", "2.0.0", "Name", "Desc", languages, params);

        languages.add("python");
        params.clear();

        assertThat(tool.supportedLanguages()).containsExactly("java");
        assertThat(tool.parameters()).containsExactly(PARAM1);

        assertThatThrownBy(() -> tool.supportedLanguages().add("c"))
                .isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> tool.parameters().clear())
                .isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    @DisplayName("supportsLanguage checks language case-insensitively and handles null/blank")
    void supportsLanguageChecks() {
        final PredefinedTool tool = new PredefinedTool(
                "pmd", "2.0.0", "Name", "Desc", List.of("java", "kotlin"), List.of());

        assertThat(tool.supportsLanguage("java")).isTrue();
        assertThat(tool.supportsLanguage("JAVA")).isTrue();
        assertThat(tool.supportsLanguage("Kotlin")).isTrue();
        assertThat(tool.supportsLanguage("python")).isFalse();
        assertThat(tool.supportsLanguage(null)).isFalse();
        assertThat(tool.supportsLanguage("   ")).isFalse();
    }

    @Test
    @DisplayName("findParameter returns the parameter by name or null if missing")
    void findParameterChecks() {
        final PredefinedTool tool = new PredefinedTool(
                "pmd", "2.0.0", "Name", "Desc", List.of("java"), List.of(PARAM1));

        assertThat(tool.findParameter("max_methods")).isSameAs(PARAM1);
        assertThat(tool.findParameter("unknown")).isNull();
        assertThat(tool.findParameter(null)).isNull();
    }
}
