package ar.edu.utn.frc.tup.p4.grading.adapter.credentials;

import ar.edu.utn.frc.tup.p4.grading.domain.port.CredentialResolver;
import ar.edu.utn.frc.tup.p4.grading.domain.target.CredentialRef;
import ar.edu.utn.frc.tup.p4.grading.domain.target.CredentialUnavailableException;
import java.util.Objects;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

/**
 * Resolves {@code env:<NAME>} references from the Spring {@link Environment}
 * on each call without caching or logging the secret (HU-10.1-T3).
 */
@Component
public final class EnvironmentCredentialResolver implements CredentialResolver {

    /** Spring environment source. */
    private final Environment environment;

    /** Allowed prefix policy for credential references. */
    private final PipelineTargetProperties properties;

    /**
     * Creates the resolver over the given environment and prefix policy.
     *
     * @param env the Spring environment
     * @param props the credential prefix configuration
     */
    public EnvironmentCredentialResolver(
            final Environment env,
            final PipelineTargetProperties props) {
        this.environment = Objects.requireNonNull(env, "environment");
        this.properties = Objects.requireNonNull(props, "properties");
    }

    @Override
    public String resolve(final String credentialRef) {
        final CredentialRef ref = CredentialRef.parse(credentialRef);
        if (!hasAllowedPrefix(ref.name())) {
            throw unavailable(ref.name());
        }
        final String value = environment.getProperty(ref.name());
        if (value == null || value.isBlank()) {
            throw unavailable(ref.name());
        }
        return value;
    }

    @Override
    public boolean isConfigured(final String credentialRef) {
        if (credentialRef == null) {
            return false;
        }
        final CredentialRef ref;
        try {
            ref = CredentialRef.parse(credentialRef);
        } catch (final IllegalArgumentException ex) {
            return false;
        }
        if (!hasAllowedPrefix(ref.name())) {
            return false;
        }
        final String value = environment.getProperty(ref.name());
        return value != null && !value.isBlank();
    }

    private boolean hasAllowedPrefix(final String variableName) {
        for (final String prefix : properties.allowedCredentialPrefixes()) {
            if (variableName.startsWith(prefix)) {
                return true;
            }
        }
        return false;
    }

    private static CredentialUnavailableException unavailable(final String variableName) {
        return new CredentialUnavailableException(
                "Credential " + variableName + " is not configured");
    }
}
