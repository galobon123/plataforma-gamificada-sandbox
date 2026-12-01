package ar.edu.utn.frc.tup.p4.security.agent.oidc;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.time.Duration;

/**
 * Configuration properties for GitHub Actions OIDC claims.
 *
 * @param issuer expected token issuer
 * @param expectedAudience expected audience (aud)
 * @param expectedRepository expected repository (repository)
 * @param expectedRef expected Git ref (ref)
 * @param expectedJobWorkflowRef expected workflow ref (job_workflow_ref)
 * @param clockSkewSeconds maximum clock skew allowed in seconds
 * @param expectedRepositoryId expected repository ID (repository_id)
 * @param expectedRepositoryOwnerId expected repository owner ID (repository_owner_id)
 * @param expectedEventName expected triggering event name
 * @param expectedRunnerEnvironment expected runner environment
 */
@ConfigurationProperties(prefix = "app.security.oidc")
public record OidcProperties(
        @DefaultValue("https://token.actions.githubusercontent.com") String issuer,
        @DefaultValue("sandbox-grader") String expectedAudience,
        String expectedRepository,
        @DefaultValue("refs/heads/main") String expectedRef,
        String expectedJobWorkflowRef,
        @DefaultValue("30") long clockSkewSeconds,
        String expectedRepositoryId,
        String expectedRepositoryOwnerId,
        @DefaultValue("workflow_dispatch") String expectedEventName,
        @DefaultValue("github-hosted") String expectedRunnerEnvironment) {

    /** Default issuer URI string for GitHub Actions OIDC. */
    public static final String DEFAULT_ISSUER = "https://token.actions.githubusercontent.com";
    /** Default clock skew tolerance in seconds. */
    public static final long DEFAULT_CLOCK_SKEW_SECONDS = 30L;

    /**
     * Compact constructor validating mandatory fields.
     */
    public OidcProperties {
        if (issuer == null || issuer.isBlank()) {
            throw new IllegalArgumentException("app.security.oidc.issuer must not be null or blank");
        }
        if (expectedAudience == null || expectedAudience.isBlank()) {
            throw new IllegalArgumentException("app.security.oidc.expected-audience must not be null or blank");
        }
        if (expectedRepository == null || expectedRepository.isBlank()) {
            throw new IllegalArgumentException("app.security.oidc.expected-repository must not be null or blank");
        }
        if (expectedRef == null || expectedRef.isBlank()) {
            throw new IllegalArgumentException("app.security.oidc.expected-ref must not be null or blank");
        }
        if (expectedJobWorkflowRef == null || expectedJobWorkflowRef.isBlank()) {
            throw new IllegalArgumentException(
                    "app.security.oidc.expected-job-workflow-ref must not be null or blank");
        }
        if (clockSkewSeconds < 0) {
            throw new IllegalArgumentException(
                    "app.security.oidc.clock-skew-seconds must be non-negative: " + clockSkewSeconds);
        }
        if (expectedRepositoryId == null || expectedRepositoryId.isBlank()) {
            throw new IllegalArgumentException(
                    "app.security.oidc.expected-repository-id must not be null or blank");
        }
        if (expectedRepositoryOwnerId == null || expectedRepositoryOwnerId.isBlank()) {
            throw new IllegalArgumentException(
                    "app.security.oidc.expected-repository-owner-id must not be null or blank");
        }
    }

    /**
     * @return the clock skew tolerance converted to {@link Duration}
     */
    public Duration clockSkewDuration() {
        return Duration.ofSeconds(clockSkewSeconds);
    }
}
