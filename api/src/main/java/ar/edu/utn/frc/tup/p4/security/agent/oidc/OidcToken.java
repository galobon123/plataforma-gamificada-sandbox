package ar.edu.utn.frc.tup.p4.security.agent.oidc;

import java.time.Instant;
import java.util.Map;
import java.util.Objects;

/**
 * Validated GitHub Actions OIDC token.
 *
 * @param subject subject claim (sub)
 * @param repository repository claim (repository)
 * @param ref Git ref branch (ref)
 * @param jobWorkflowRef workflow ref (job_workflow_ref)
 * @param runId workflow run ID (run_id)
 * @param runAttempt workflow run attempt (run_attempt)
 * @param actor actor username (actor)
 * @param expiresAt expiration instant (exp)
 * @param issuedAt issue instant (iat)
 * @param claims unmodifiable raw claims
 */
@SuppressWarnings("PMD.UnusedAssignment")
public record OidcToken(
        String subject,
        String repository,
        String ref,
        String jobWorkflowRef,
        String runId,
        String runAttempt,
        String actor,
        Instant expiresAt,
        Instant issuedAt,
        Map<String, Object> claims) {

    /**
     * Compact constructor validating non-null requirements.
     */
    public OidcToken {
        Objects.requireNonNull(subject, "subject must not be null");
        Objects.requireNonNull(repository, "repository must not be null");
        Objects.requireNonNull(ref, "ref must not be null");
        Objects.requireNonNull(jobWorkflowRef, "jobWorkflowRef must not be null");
        Objects.requireNonNull(expiresAt, "expiresAt must not be null");
        claims = claims != null ? Map.copyOf(claims) : Map.of();
    }
}
