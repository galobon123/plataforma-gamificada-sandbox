package ar.edu.utn.frc.tup.p4.shared.config;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.util.PropertyPlaceholderHelper;

import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Properties;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Guards the dev/prod profile separation (issue #289).
 *
 * <p>Reads the real {@code application*.properties} from {@code src/main/resources}
 * (the test classpath shadows {@code application.properties} with its own copy) and
 * resolves placeholders against an EMPTY environment, so a required key without a
 * default shows up as an unresolvable placeholder.
 */
class ProfileSeparationGuardTest {

    private static final Path MAIN = Path.of("src/main/resources");

    /** Keys no validator checks downstream: they must be the bare {@code ${VAR}} so a missing value fails the startup. */
    private static final Set<String> BARE_IN_PROD = Set.of(
            "app.url",
            "spring.datasource.url",
            "spring.datasource.username",
            "spring.datasource.password");

    /** Keys rejected by an {@code isBlank()} validator: they must be exactly {@code ${VAR:}}. */
    private static final Set<String> BLANK_IN_PROD = Set.of(
            "app.security.oidc.expected-repository",
            "app.security.oidc.expected-repository-id",
            "app.security.oidc.expected-repository-owner-id",
            "app.security.oidc.expected-job-workflow-ref",
            "spring.kafka.bootstrap-servers");

    /** Keys that the prod profile must take from the environment, with no usable default. */
    private static final Set<String> REQUIRED_IN_PROD = Stream.concat(BARE_IN_PROD.stream(), BLANK_IN_PROD.stream())
            .collect(Collectors.toUnmodifiableSet());

    private static Properties load(String name) throws IOException {
        Properties props = new Properties();
        try (Reader reader = Files.newBufferedReader(MAIN.resolve(name), StandardCharsets.UTF_8)) {
            props.load(reader);
        }
        return props;
    }

    private static Properties prodEffective() throws IOException {
        Properties merged = load("application.properties");
        merged.putAll(load("application-prod.properties"));
        return merged;
    }

    @Test
    @DisplayName("base config must not activate any profile")
    void baseDoesNotActivateAProfile() throws IOException {
        assertThat(load("application.properties").getProperty("spring.profiles.active"))
                .as("prod must be selected explicitly; the base file must not force dev")
                .isNull();
    }

    @Test
    @DisplayName("prod-effective config has no personal literals and no localhost")
    void prodHasNoPersonalLiteralsNorLocalhost() throws IOException {
        Map<String, String> offenders = new TreeMap<>();
        prodEffective().forEach((k, v) -> {
            String value = v.toString().toLowerCase();
            if (value.contains("lautarogperez") || value.contains("localhost")) {
                offenders.put(k.toString(), v.toString());
            }
        });
        assertThat(offenders).as("personal or localhost values in prod-effective config").isEmpty();
    }

    @Test
    @DisplayName("required prod keys have no default and nothing else is left unresolvable")
    void emptyEnvironmentLeavesOnlyRequiredKeysUnsatisfied() throws IOException {
        Properties merged = prodEffective();
        PropertyPlaceholderHelper helper = new PropertyPlaceholderHelper("${", "}", ":", null, false);
        Set<String> unresolved = new TreeSet<>();
        Set<String> withDefault = new TreeSet<>();
        merged.forEach((k, v) -> {
            try {
                helper.replacePlaceholders(v.toString(), merged::getProperty);
            } catch (IllegalArgumentException e) {
                unresolved.add(k.toString());
            }
        });
        for (String key : BARE_IN_PROD) {
            if (!merged.getProperty(key, "").matches("\\$\\{[A-Z0-9_]+}")) {
                withDefault.add(key + " (expected bare ${VAR})");
            }
        }
        for (String key : BLANK_IN_PROD) {
            if (!merged.getProperty(key, "").matches("\\$\\{[A-Z0-9_]+:}")) {
                withDefault.add(key + " (expected ${VAR:})");
            }
        }
        assertThat(withDefault).as("required keys written in the wrong placeholder form").isEmpty();
        assertThat(REQUIRED_IN_PROD).containsAll(unresolved);
    }

    @Test
    @DisplayName("dev-effective config resolves with an empty environment and keeps the keys prod requires")
    void devResolvesWithEmptyEnvironment() throws IOException {
        Properties merged = load("application.properties");
        merged.putAll(load("application-dev.properties"));
        PropertyPlaceholderHelper helper = new PropertyPlaceholderHelper("${", "}", ":", null, false);
        merged.forEach((k, v) -> helper.replacePlaceholders(v.toString(), merged::getProperty));
        assertThat(merged.stringPropertyNames())
                .contains("app.url", "spring.kafka.bootstrap-servers",
                        "app.security.oidc.expected-repository", "app.security.oidc.expected-job-workflow-ref");
    }

    @Test
    @DisplayName("prod runs Flyway explicitly")
    void prodEnablesFlyway() throws IOException {
        assertThat(load("application-prod.properties").getProperty("spring.flyway.enabled")).isEqualTo("true");
    }

    @Test
    @DisplayName("V16 keeps sandbox_worker unable to log in")
    void v16SetsSandboxWorkerNoLogin() throws IOException {
        String sql = Files.readString(MAIN.resolve("db/migration/V16__retire_sandbox_worker_role.sql"));
        assertThat(sql).contains("ALTER ROLE sandbox_worker NOLOGIN");
    }
}
