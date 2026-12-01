package ar.edu.utn.frc.tup.p4.security.agent;

import ar.edu.utn.frc.tup.p4.security.agent.oidc.InvalidTokenException;
import ar.edu.utn.frc.tup.p4.security.agent.oidc.JwksKeyProvider;
import ar.edu.utn.frc.tup.p4.security.agent.oidc.OidcConfiguration;
import ar.edu.utn.frc.tup.p4.security.agent.oidc.OidcTokenValidator;
import ar.edu.utn.frc.tup.p4.shared.config.ClockConfig;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.NoSuchAlgorithmException;
import java.security.Signature;
import java.time.Instant;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.TreeMap;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Issue #220: the agent routes live in sandbox-service, so its main
 * application.properties carries the OIDC block. Without OIDC_EXPECTED_REPOSITORY_ID
 * and OIDC_EXPECTED_REPOSITORY_OWNER_ID the api must still boot (tests, local runs,
 * the compose) and must reject every token. The test resources replace the main
 * application.properties on the classpath, so this test reads the main file from disk
 * (surefire runs with the module directory as working directory).
 */
class AgentMainPropertiesTest {

    private static final String OIDC_PREFIX = "app.security.oidc.";
    private static final Path MAIN_PROPERTIES = Path.of("src", "main", "resources", "application.properties");
    private static final Path DEV_PROPERTIES = Path.of("src", "main", "resources", "application-dev.properties");
    private static final Path TEST_PROPERTIES = Path.of("src", "test", "resources", "application.properties");
    private static final String AGENT_ROUTES_PACKAGE = "ar.edu.utn.frc.tup.p4.grading.adapter.controller";
    private static final KeyPair TRUSTED_KEY = newKeyPair();
    private static final ObjectMapper MAPPER = new ObjectMapper();

    @Test
    @DisplayName("Con el bloque OIDC de main y sin variables de entorno, los beans OIDC arrancan")
    void mainOidcBlockBootsWithoutEnvironmentVariables() throws IOException {
        runnerWithMainOidcBlock().run(context -> assertThat(context).hasNotFailed());
    }

    @Test
    @DisplayName("El default de main rechaza un token bien firmado del repo y el workflow esperados")
    void mainDefaultsRejectEveryToken() throws IOException {
        final String token = signedToken(mainOidcEntries());

        runnerWithMainOidcBlock().run(context -> assertThatThrownBy(
                () -> context.getBean(OidcTokenValidator.class).validate(token))
                .isInstanceOf(InvalidTokenException.class)
                .hasMessageContaining("repository_id"));
    }

    @Test
    @DisplayName("El application.properties de test repite el bloque OIDC de main")
    void testPropertiesRepeatTheMainOidcBlock() throws IOException {
        final Map<String, String> main = mainOidcEntries();

        assertThat(main).containsKeys(OIDC_PREFIX + "expected-repository-id",
                OIDC_PREFIX + "expected-repository-owner-id");
        // Repo, workflow-ref and ids live in the dev profile (prod requires env vars); the
        // test file keeps its own values for them, so only the keys must match.
        assertThat(oidcEntries(TEST_PROPERTIES)).containsKeys(main.keySet().toArray(String[]::new));
    }

    @Test
    @DisplayName("Las rutas del agente quedan fuera del escaneo de springdoc a proposito")
    void agentPackagesStayOutOfTheOpenApiScan() throws IOException {
        // springdoc scans each listed package and all its subpackages. The agent routes live in the package
        // grading.adapter.controller, so neither that package nor any ancestor of it may be listed.
        // Subpackages such as grading.adapter.controller.profile hold other controllers and may be listed.
        for (final Path properties : List.of(MAIN_PROPERTIES, TEST_PROPERTIES)) {
            final List<String> scanned = Arrays.stream(
                            load(properties).getProperty("springdoc.packages-to-scan").split(","))
                    .map(String::trim)
                    .toList();

            assertThat(scanned)
                    .as("springdoc.packages-to-scan of %s", properties)
                    .noneMatch(scannedPackage -> AGENT_ROUTES_PACKAGE.equals(scannedPackage)
                            || AGENT_ROUTES_PACKAGE.startsWith(scannedPackage + "."))
                    .noneMatch(scannedPackage -> scannedPackage.contains(".security"));
        }
    }

    private static ApplicationContextRunner runnerWithMainOidcBlock() throws IOException {
        final String[] pairs = mainOidcEntries().entrySet().stream()
                .map(entry -> entry.getKey() + "=" + entry.getValue())
                .toArray(String[]::new);
        return new ApplicationContextRunner()
                .withUserConfiguration(ClockConfig.class, OidcConfiguration.class)
                .withBean(ObjectMapper.class, ObjectMapper::new)
                .withBean("trustedKeyProvider", JwksKeyProvider.class, () -> kid -> TRUSTED_KEY.getPublic(),
                        definition -> definition.setPrimary(true))
                .withPropertyValues(pairs);
    }

    /** OIDC block as the dev profile sees it: base file overridden by dev, placeholders resolved. */
    private static Map<String, String> mainOidcEntries() throws IOException {
        final Properties merged = load(MAIN_PROPERTIES);
        merged.putAll(load(DEV_PROPERTIES));
        final org.springframework.util.PropertyPlaceholderHelper helper =
                new org.springframework.util.PropertyPlaceholderHelper("${", "}", ":", null, false);
        final Map<String, String> entries = new TreeMap<>();
        merged.forEach((key, value) -> {
            if (key.toString().startsWith(OIDC_PREFIX)) {
                entries.put(key.toString(), helper.replacePlaceholders(value.toString(), merged::getProperty));
            }
        });
        return entries;
    }

    private static Map<String, String> oidcEntries(final Path path) throws IOException {
        final Map<String, String> entries = new TreeMap<>();
        load(path).forEach((key, value) -> {
            if (key.toString().startsWith(OIDC_PREFIX)) {
                entries.put(key.toString(), value.toString());
            }
        });
        return entries;
    }

    private static Properties load(final Path path) throws IOException {
        final Properties properties = new Properties();
        try (Reader reader = Files.newBufferedReader(path, StandardCharsets.UTF_8)) {
            properties.load(reader);
        }
        return properties;
    }

    private static String signedToken(final Map<String, String> main) {
        final Map<String, Object> claims = new HashMap<>();
        claims.put("iss", main.get(OIDC_PREFIX + "issuer"));
        claims.put("aud", main.get(OIDC_PREFIX + "expected-audience"));
        claims.put("repository", main.get(OIDC_PREFIX + "expected-repository"));
        claims.put("repository_id", "123456789");
        claims.put("repository_owner_id", "987654321");
        claims.put("ref", main.get(OIDC_PREFIX + "expected-ref"));
        claims.put("job_workflow_ref", main.get(OIDC_PREFIX + "expected-job-workflow-ref"));
        claims.put("event_name", "workflow_dispatch");
        claims.put("runner_environment", "github-hosted");
        claims.put("run_id", "998877");
        claims.put("run_attempt", "1");
        claims.put("iat", Instant.now().getEpochSecond());
        claims.put("exp", Instant.now().plusSeconds(300).getEpochSecond());
        try {
            final String signingInput = encode(MAPPER.writeValueAsBytes(
                    Map.of("alg", "RS256", "typ", "JWT", "kid", "main-defaults")))
                    + "." + encode(MAPPER.writeValueAsBytes(claims));
            final Signature signature = Signature.getInstance("SHA256withRSA");
            signature.initSign(TRUSTED_KEY.getPrivate());
            signature.update(signingInput.getBytes(StandardCharsets.UTF_8));
            return signingInput + "." + encode(signature.sign());
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to sign the test token", ex);
        }
    }

    private static String encode(final byte[] bytes) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private static KeyPair newKeyPair() {
        try {
            final KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            return generator.generateKeyPair();
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }
}
