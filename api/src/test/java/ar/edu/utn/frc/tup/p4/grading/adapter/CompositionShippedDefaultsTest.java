package ar.edu.utn.frc.tup.p4.grading.adapter;

import java.io.IOException;
import java.util.Properties;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.support.PropertiesLoaderUtils;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Pins the composition defaults the api ships in {@code src/main/resources/application.properties}: composition
 * grading and per-component grading are on, and the graded-component cap is 4. Turning a flag off is an operator
 * decision (the {@code SANDBOX_COMPOSITION_*} environment variables), never a silent change of the shipped file.
 */
class CompositionShippedDefaultsTest {

    /** The main file; the test classpath has its own application.properties that shadows it. Surefire runs in api/. */
    private static final String SHIPPED = "src/main/resources/application.properties";

    private static Properties shipped() throws IOException {
        return PropertiesLoaderUtils.loadProperties(new FileSystemResource(SHIPPED));
    }

    @Test
    void compositionGradingIsOnByDefault() throws IOException {
        assertThat(shipped().getProperty("sandbox.composition.enabled")).isEqualTo("true");
    }

    @Test
    void perComponentGradingIsOnByDefault() throws IOException {
        assertThat(shipped().getProperty("sandbox.composition.per-component.enabled")).isEqualTo("true");
    }

    @Test
    void theGradedComponentCapIsFour() throws IOException {
        assertThat(shipped().getProperty("sandbox.composition.max-graded-components")).isEqualTo("4");
    }
}
