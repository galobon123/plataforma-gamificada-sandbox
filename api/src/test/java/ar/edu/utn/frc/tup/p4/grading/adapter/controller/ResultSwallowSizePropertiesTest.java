package ar.edu.utn.frc.tup.p4.grading.adapter.controller;

import ar.edu.utn.frc.tup.p4.grading.domain.manifest.ManifestLimits;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.util.unit.DataSize;

import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * HU-3.1-T10: Tomcat drains an ignored body up to max-swallow-size before it
 * closes the connection, so the agent can read the 413 SANDBOX_RESULT_TOO_LARGE. The
 * value must match the largest body nginx lets through (MAX_RESULT_BYTES);
 * this pins it so neither side drifts. The test resources replace the main
 * application.properties on the classpath, so both files are read from disk.
 */
class ResultSwallowSizePropertiesTest {

    private static final String SWALLOW = "server.tomcat.max-swallow-size";
    private static final Path MAIN_PROPERTIES = Path.of("src", "main", "resources", "application.properties");
    private static final Path TEST_PROPERTIES = Path.of("src", "test", "resources", "application.properties");

    @Test
    @DisplayName("main fija el max-swallow-size de Tomcat igual al tope de nginx (MAX_RESULT_BYTES)")
    void mainPinsTheSwallowSizeToTheNginxCap() throws IOException {
        final String value = load(MAIN_PROPERTIES).getProperty(SWALLOW);

        assertThat(value).as(SWALLOW + " in main").isNotBlank();
        assertThat(DataSize.parse(value).toBytes()).isEqualTo(ManifestLimits.MAX_RESULT_BYTES);
    }

    @Test
    @DisplayName("El application.properties de test repite el max-swallow-size de main")
    void testPropertiesRepeatTheMainSwallowSize() throws IOException {
        assertThat(load(TEST_PROPERTIES).getProperty(SWALLOW))
                .isEqualTo(load(MAIN_PROPERTIES).getProperty(SWALLOW));
    }

    private static Properties load(final Path path) throws IOException {
        final Properties properties = new Properties();
        try (Reader reader = Files.newBufferedReader(path, StandardCharsets.UTF_8)) {
            properties.load(reader);
        }
        return properties;
    }
}
