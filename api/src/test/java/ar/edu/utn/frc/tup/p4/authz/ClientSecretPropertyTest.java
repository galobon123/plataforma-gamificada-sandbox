package ar.edu.utn.frc.tup.p4.authz;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Properties;
import org.junit.jupiter.api.Test;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;

/**
 * Resolves {@code app.client-secret} of the real (main) {@code application.properties} against the keys the
 * Vault Agent renders into {@code app.env}, which Spring imports as a properties file in production.
 */
class ClientSecretPropertyTest {

    private static final Path MAIN_PROPERTIES = Path.of("src/main/resources/application.properties");

    private static String resolve(final Map<String, Object> appEnv) throws IOException {
        final Properties main = new Properties();
        try (InputStream in = Files.newInputStream(MAIN_PROPERTIES)) {
            main.load(in);
        }
        final StandardEnvironment environment = new StandardEnvironment();
        environment.getPropertySources().addFirst(new MapPropertySource("appEnv", appEnv));
        return environment.resolvePlaceholders(main.getProperty("app.client-secret"));
    }

    @Test
    void sandboxOwnKeyWinsOverTheTeamWideOne() throws IOException {
        assertThat(resolve(Map.of(
                "APP_CLIENT_SECRET", "community-secret",
                "APP_CLIENT_SECRET_SANDBOX_SERVICE", "sandbox-secret")))
                .isEqualTo("sandbox-secret");
    }

    @Test
    void fallsBackToTheTeamWideKeyWhenSandboxHasNoOwnSlot() throws IOException {
        assertThat(resolve(Map.of("APP_CLIENT_SECRET", "legacy-secret"))).isEqualTo("legacy-secret");
    }

    @Test
    void isEmptyWhenNeitherKeyIsRendered() throws IOException {
        assertThat(resolve(Map.of())).isEmpty();
    }
}
