package ar.edu.utn.frc.tup.p4.grading.adapter.github;

import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.io.support.ResourcePropertySource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PracticalGitHubTokenPropertiesTest {

    private static PracticalGitHubTokenProperties enabled(final String gatewayUrl,
            final boolean allowInsecure, final String scope) {
        return new PracticalGitHubTokenProperties(true, gatewayUrl, "practical-challenge-service", scope,
                "/api/practical-challenge/workspace/github/installation-tokens", 5000L, allowInsecure);
    }

    @Test
    void acceptsACompleteHttpsConfiguration() {
        final PracticalGitHubTokenProperties properties =
                enabled("https://gateway.example", false, "agreed.scope");

        assertTrue(properties.enabled());
        assertEquals("practical-challenge-service", properties.audience());
        assertEquals("agreed.scope", properties.scope());
    }

    @Test
    void allowsAnEmptyConfigurationWhileDisabled() {
        final PracticalGitHubTokenProperties properties = new PracticalGitHubTokenProperties(
                false, null, null, null, null, 0L, false);

        assertFalse(properties.enabled());
    }

    @Test
    void rejectsMissingOperationalValuesWhenEnabled() {
        assertThrows(IllegalArgumentException.class,
                () -> new PracticalGitHubTokenProperties(true, " ", "practical-challenge-service",
                        "agreed.scope", "/token", 5000L, false));
        assertThrows(IllegalArgumentException.class,
                () -> new PracticalGitHubTokenProperties(true, "https://gateway.example",
                        " ", "agreed.scope", "/token", 5000L, false));
        assertThrows(IllegalArgumentException.class,
                () -> new PracticalGitHubTokenProperties(true, "https://gateway.example",
                        "practical-challenge-service", " ", "/token", 5000L, false));
        assertThrows(IllegalArgumentException.class,
                () -> new PracticalGitHubTokenProperties(true, "https://gateway.example",
                        "practical-challenge-service", "agreed.scope", "/token", 0L, false));
    }

    @Test
    void rejectsAnInsecureGatewayWithoutTheOptIn() {
        final IllegalArgumentException failure = assertThrows(IllegalArgumentException.class,
                () -> enabled("http://gateway.example", false, "agreed.scope"));

        assertTrue(failure.getMessage().contains("allow-insecure-http"));
    }

    @Test
    void acceptsAnInsecureGatewayWithTheOptIn() {
        assertTrue(enabled("http://gateway.example", true, "agreed.scope").allowInsecureHttp());
    }

    @Test
    void rejectsANonHttpGateway() {
        assertThrows(IllegalArgumentException.class,
                () -> enabled("ftp://gateway.example", false, "agreed.scope"));
        assertThrows(IllegalArgumentException.class,
                () -> enabled("not-a-url", false, "agreed.scope"));
    }

    @Test
    void rejectsUserInfoInTheGateway() {
        assertThrows(IllegalArgumentException.class,
                () -> enabled("https://user:secret@gateway.example", false, "agreed.scope"));
    }

    @Test
    void rejectsAnInstallationPathThatIsNotASameOriginPath() {
        assertThrows(IllegalArgumentException.class, () -> withPath("https://foreign.example/steal"));
        assertThrows(IllegalArgumentException.class, () -> withPath("//foreign.example/steal"));
        assertThrows(IllegalArgumentException.class, () -> withPath("../steal"));
        assertThrows(IllegalArgumentException.class, () -> withPath("/path?next=https://foreign"));
        assertThrows(IllegalArgumentException.class, () -> withPath("/path#fragment"));
    }

    @Test
    void toStringNeverExposesTheGatewayUrl() {
        final String rendered = enabled("https://gateway.example", false, "agreed.scope").toString();

        assertFalse(rendered.contains("gateway.example"));
        assertTrue(rendered.contains("gatewayUrl=<configured>"));
    }

    private static PracticalGitHubTokenProperties withPath(final String path) {
        return new PracticalGitHubTokenProperties(true, "https://gateway.example",
                "practical-challenge-service", "agreed.scope", path, 5000L, false);
    }

    @Test
    void resolvesTheGatewayUrlFromGatewayUrlInTheDevProfileWhenTheSpecificVariableIsAbsent() throws Exception {
        final StandardEnvironment env = new StandardEnvironment();
        env.getPropertySources().addFirst(new ResourcePropertySource("file:src/main/resources/application.properties"));
        env.getPropertySources().addFirst(new ResourcePropertySource("file:src/main/resources/application-dev.properties"));
        env.getPropertySources().addFirst(new MapPropertySource("test", Map.of(
                "GATEWAY_URL", "https://gateway.example",
                "app.github.practical.enabled", "true",
                "app.github.practical.scope", "agreed.scope")));

        final PracticalGitHubTokenProperties properties = Binder.get(env)
                .bind("app.github.practical", PracticalGitHubTokenProperties.class).get();

        assertEquals("https://gateway.example", properties.gatewayUrl());
    }
}
