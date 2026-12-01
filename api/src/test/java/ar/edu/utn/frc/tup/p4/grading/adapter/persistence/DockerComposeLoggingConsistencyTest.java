package ar.edu.utn.frc.tup.p4.grading.adapter.persistence;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.yaml.snakeyaml.Yaml;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Docker compose services must define log rotation explicitly to prevent unbounded
 * log growth on long-running deployments and shared execution hosts.
 */
class DockerComposeLoggingConsistencyTest {

    private static Path fromRepoRoot(final String relative) {
        final Path fromModule = Path.of("..", relative);
        return Files.exists(fromModule) ? fromModule : Path.of(relative);
    }

    @DisplayName("every service in compose files defines json-file log rotation with max-size and max-file")
    @ParameterizedTest
    @ValueSource(strings = {
            ".compose/docker-compose.yml",
            ".compose/docker-compose.jenkins.yml",
            ".compose/docker-compose.mesh-hybrid.yml",
            ".tpi/platform/docker-compose.yml",
            ".tpi/platform/docker-compose.mesh.yml",
            ".tpi/platform/docker-compose.vault.yml"
    })
    void everyServiceHasLoggingConfigured(final String file) throws IOException {
        final Path path = fromRepoRoot(file);
        assertThat(path).exists();

        // Docker compose supports '!reset' extension tag to clear parent settings.
        // Stripping '!reset' allows standard SnakeYaml parsing without custom tag descriptors.
        final String yamlContent = Files.readString(path).replace("!reset", "");
        final Map<String, Object> root = new Yaml().load(yamlContent);
        assertThat(root).as("%s is a valid YAML document", file).isNotNull();

        @SuppressWarnings("unchecked")
        final Map<String, Object> services = (Map<String, Object>) root.get("services");
        assertThat(services).as("%s defines services", file).isNotEmpty();

        for (Map.Entry<String, Object> entry : services.entrySet()) {
            final String serviceName = entry.getKey();
            @SuppressWarnings("unchecked")
            final Map<String, Object> serviceDef = (Map<String, Object>) entry.getValue();

            assertThat(serviceDef)
                    .as("service %s in %s has logging configured", serviceName, file)
                    .containsKey("logging");

            @SuppressWarnings("unchecked")
            final Map<String, Object> logging = (Map<String, Object>) serviceDef.get("logging");
            assertThat(logging)
                    .as("logging section of service %s in %s", serviceName, file)
                    .isNotNull();

            assertThat(logging.get("driver"))
                    .as("logging driver of service %s in %s", serviceName, file)
                    .isEqualTo("json-file");

            @SuppressWarnings("unchecked")
            final Map<String, Object> options = (Map<String, Object>) logging.get("options");
            assertThat(options)
                    .as("logging options of service %s in %s", serviceName, file)
                    .isNotNull();

            assertThat(options.get("max-size"))
                    .as("logging max-size of service %s in %s", serviceName, file)
                    .isEqualTo("10m");

            assertThat(options.get("max-file"))
                    .as("logging max-file of service %s in %s", serviceName, file)
                    .isEqualTo("3");
        }
    }
}
