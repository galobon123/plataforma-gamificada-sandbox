package ar.edu.utn.frc.tup.p4.grading.adapter.credentials;

import ar.edu.utn.frc.tup.p4.grading.domain.target.CredentialUnavailableException;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EnvironmentCredentialResolverTest {

    private static final List<String> DEFAULT_PREFIXES =
            List.of("GITHUB_ACTIONS_", "JENKINS_", "PIPELINE_TARGET_");

    private static EnvironmentCredentialResolver resolver(final MockEnvironment env) {
        return new EnvironmentCredentialResolver(
                env, new PipelineTargetProperties(DEFAULT_PREFIXES));
    }

    @Test
    void resolvesConfiguredAllowedVariable() {
        final String secret = "ghs_test_secret_token";
        final MockEnvironment env = new MockEnvironment()
                .withProperty("GITHUB_ACTIONS_TOKEN", secret);
        final EnvironmentCredentialResolver resolver = resolver(env);

        assertEquals(secret, resolver.resolve("env:GITHUB_ACTIONS_TOKEN"));
        assertTrue(resolver.isConfigured("env:GITHUB_ACTIONS_TOKEN"));
    }

    @Test
    void throwsWhenVariableIsMissing() {
        final EnvironmentCredentialResolver resolver = resolver(new MockEnvironment());

        final CredentialUnavailableException ex = assertThrows(
                CredentialUnavailableException.class,
                () -> resolver.resolve("env:GITHUB_ACTIONS_TOKEN"));

        assertEquals("Credential GITHUB_ACTIONS_TOKEN is not configured", ex.getMessage());
        assertFalse(resolver.isConfigured("env:GITHUB_ACTIONS_TOKEN"));
    }

    @Test
    void throwsWhenVariableIsBlankWithoutExposingValue() {
        final String blankValue = "   ";
        final MockEnvironment env = new MockEnvironment()
                .withProperty("GITHUB_ACTIONS_TOKEN", blankValue);
        final EnvironmentCredentialResolver resolver = resolver(env);

        final CredentialUnavailableException ex = assertThrows(
                CredentialUnavailableException.class,
                () -> resolver.resolve("env:GITHUB_ACTIONS_TOKEN"));

        assertEquals("Credential GITHUB_ACTIONS_TOKEN is not configured", ex.getMessage());
        assertFalse(resolver.isConfigured("env:GITHUB_ACTIONS_TOKEN"));
    }

    @Test
    void rejectsVariableOutsideAllowedPrefixesEvenWhenPresentInEnvironment() {
        final String dbSecret = "super_secret_db_password";
        final MockEnvironment env = new MockEnvironment()
                .withProperty("SPRING_DATASOURCE_PASSWORD", dbSecret);
        final EnvironmentCredentialResolver resolver = resolver(env);

        final CredentialUnavailableException ex = assertThrows(
                CredentialUnavailableException.class,
                () -> resolver.resolve("env:SPRING_DATASOURCE_PASSWORD"));

        assertFalse(ex.getMessage().contains(dbSecret));
        assertFalse(resolver.isConfigured("env:SPRING_DATASOURCE_PASSWORD"));
    }

    @Test
    void isConfiguredReturnsFalseAndNeverThrowsOnInvalidReferences() {
        final EnvironmentCredentialResolver resolver = resolver(new MockEnvironment());

        assertFalse(resolver.isConfigured(null));
        assertFalse(resolver.isConfigured(""));
        assertFalse(resolver.isConfigured("ghp_abc123"));
        assertFalse(resolver.isConfigured("vault:GITHUB_ACTIONS_TOKEN"));
    }
}
