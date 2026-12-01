package ar.edu.utn.frc.tup.p4.config;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Properties;
import org.junit.jupiter.api.Test;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;
import static org.assertj.core.api.Assertions.assertThat;

class BuildInfoPropertiesTest {
    private static StandardEnvironment environment(Map<String, Object> imageEnvironment) throws IOException {
        Properties file = new Properties();
        // src/test/resources has its own application.properties, so the one the image ships is read by path.
        try (InputStream in = Files.newInputStream(Path.of("src/main/resources/application.properties"))) {
            file.load(in);
        }
        StandardEnvironment env = new StandardEnvironment();
        env.getPropertySources().replace(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME,
                new MapPropertySource(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME, imageEnvironment));
        env.getPropertySources().addLast(new MapPropertySource("application", Map.copyOf((Map) file)));
        return env;
    }

    @Test
    void infoPublishesTheCommitTheImageWasBuiltFrom() throws IOException {
        StandardEnvironment env = environment(Map.of("SANDBOX_BUILD_COMMIT", "5175ce04c0ffee"));

        assertThat(env.getProperty("management.info.env.enabled")).isEqualTo("true");
        assertThat(env.getProperty("info.image.commit")).isEqualTo("5175ce04c0ffee");
        assertThat(env.getProperty("management.endpoints.web.exposure.include")).contains("info");
    }

    @Test
    void anImageBuiltWithoutTheArgumentSaysUnknown() throws IOException {
        assertThat(environment(Map.of()).getProperty("info.image.commit")).isEqualTo("unknown");
    }
}
