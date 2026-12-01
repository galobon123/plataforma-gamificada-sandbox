package ar.edu.utn.frc.tup.p4.shared;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

/** The tolerant reader of {@code tool_version}: never throws, anything unusable is null (CR2-1). */
class ToolVersionReaderTest {

    @Test
    @DisplayName("reads the version of a complete snapshot and ignores every other key")
    void readsTheVersion() {
        assertThat(ToolVersionReader.read("{\"image\":\"x\",\"tool_version\":\"1.2.2\",\"extra\":[1,{}]}"))
                .isEqualTo("1.2.2");
    }

    @Test
    @DisplayName("reads the version even when required keys of the snapshot are missing")
    void readsFromAPartialSnapshot() {
        assertThat(ToolVersionReader.read("{\"tool_version\":\"2.0\"}")).isEqualTo("2.0");
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"  ", "{", "not json", "[1,2]", "\"text\"", "42", "null", "{}",
        "{\"tool_version\":null}", "{\"tool_version\":5}", "{\"tool_version\":true}",
        "{\"tool_version\":{\"a\":1}}", "{\"tool_version\":[\"1\"]}", "{\"tool_version\":\"\"}",
        "{\"tool_version\":\"   \"}"})
    @DisplayName("anything that is not a non-blank string version is null, without throwing")
    void unusableInputIsNull(final String json) {
        assertThat(ToolVersionReader.read(json)).isNull();
    }
}
