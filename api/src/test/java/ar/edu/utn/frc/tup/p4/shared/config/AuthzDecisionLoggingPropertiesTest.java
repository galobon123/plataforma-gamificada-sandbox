package ar.edu.utn.frc.tup.p4.shared.config;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The root logger stays at WARN, so the authz-starter decision line (INFO) would never be emitted
 * and a 403 from {@code @RequirePermission} could not be explained. The test resources replace the
 * main application.properties on the classpath, so the main file is read from disk (surefire runs
 * with the module directory as working directory).
 */
class AuthzDecisionLoggingPropertiesTest {

    private static final Path MAIN_PROPERTIES = Path.of("src/main/resources/application.properties");
    private static final Path TEST_PROPERTIES = Path.of("src/test/resources/application.properties");

    @Test
    @DisplayName("keeps the authz decision logger at INFO while the root logger is WARN")
    void emitsAuthzDecisionsWithRootAtWarn() throws IOException {
        final Properties properties = new Properties();
        try (Reader reader = Files.newBufferedReader(MAIN_PROPERTIES, StandardCharsets.UTF_8)) {
            properties.load(reader);
        }

        assertThat(properties.getProperty("logging.level.root")).isEqualTo("WARN");
        assertThat(properties.getProperty("logging.level.ar.edu.utn.frc.tup.p4.authz.DecisionLogger"))
                .isEqualTo("INFO");
    }

    @Test
    @DisplayName("keeps the authz decision logger at INFO in test resources as well")
    void emitsAuthzDecisionsWithRootAtWarnInTestResources() throws IOException {
        final Properties properties = new Properties();
        try (Reader reader = Files.newBufferedReader(TEST_PROPERTIES, StandardCharsets.UTF_8)) {
            properties.load(reader);
        }

        assertThat(properties.getProperty("logging.level.root")).isEqualTo("WARN");
        assertThat(properties.getProperty("logging.level.ar.edu.utn.frc.tup.p4.authz.DecisionLogger"))
                .isEqualTo("INFO");
    }
}
