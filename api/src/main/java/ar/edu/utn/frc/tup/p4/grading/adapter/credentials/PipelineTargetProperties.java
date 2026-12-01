package ar.edu.utn.frc.tup.p4.grading.adapter.credentials;

import java.util.List;
import java.util.Locale;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Configuration properties for pipeline execution targets (HU-10.1-T3).
 *
 * @param allowedCredentialPrefixes allowed variable prefixes
 */
@ConfigurationProperties(prefix = "app.pipeline-targets")
public record PipelineTargetProperties(
        @DefaultValue({"GITHUB_ACTIONS_", "JENKINS_", "PIPELINE_TARGET_"})
        List<String> allowedCredentialPrefixes) {

    /**
     * Rejects null, empty, or blank prefix entries.
     */
    public PipelineTargetProperties {
        if (allowedCredentialPrefixes == null || allowedCredentialPrefixes.isEmpty()) {
            throw new IllegalArgumentException(
                    "app.pipeline-targets.allowed-credential-prefixes must not be empty");
        }
        for (final String prefix : allowedCredentialPrefixes) {
            if (prefix == null || prefix.isBlank()) {
                throw new IllegalArgumentException(
                        "app.pipeline-targets.allowed-credential-prefixes must not contain blanks");
            }
        }
    }

    /**
     * Returns an unmodifiable, upper-cased view of the allowed credential prefixes,
     * because variable names are upper-case and matched case-sensitively.
     *
     * @return immutable prefix list
     */
    @Override
    public List<String> allowedCredentialPrefixes() {
        return allowedCredentialPrefixes.stream()
                .map(prefix -> prefix.toUpperCase(Locale.ROOT))
                .toList();
    }
}
