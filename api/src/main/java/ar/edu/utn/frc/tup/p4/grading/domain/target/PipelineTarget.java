package ar.edu.utn.frc.tup.p4.grading.domain.target;

import java.time.Instant;
import java.util.Objects;

/**
 * Domain representation of a registered grading execution target (HU-10.1-T2).
 *
 * <p>Never stores or exposes a resolved secret value; only the symbolic
 * {@code credentialRef} (such as {@code env:GITHUB_ACTIONS_TOKEN}) is held.</p>
 *
 * @param id                    database identifier (null before persistence)
 * @param name                  unique display name
 * @param kind                  CI backend kind
 * @param repo                  repository identifier ({@code owner/name})
 * @param workflow              workflow file or Jenkins job path
 * @param ref                   Git branch or ref to dispatch
 * @param baseUrl               Jenkins base URL (null for GitHub Actions)
 * @param credentialRef         symbolic credential reference ({@code env:VAR_NAME})
 * @param oidcRepositoryId      informational numeric GitHub {@code repository_id} (optional); for a
 *                              GitHub Actions target it may only repeat the trusted repository's
 *                              {@code app.security.oidc.expected-repository-id} (issue #550)
 * @param oidcRepositoryOwnerId informational numeric GitHub {@code repository_owner_id} (optional);
 *                              for a GitHub Actions target it may only repeat the trusted
 *                              repository's {@code app.security.oidc.expected-repository-owner-id}
 * @param active                whether this target is enabled for new runs
 * @param defaultTarget         whether this target is the single platform default
 * @param createdAt             creation timestamp
 * @param updatedAt             last modification timestamp
 * @param updatedBy             identifier of the user who last modified this target
 */
public record PipelineTarget(
        Long id,
        String name,
        PipelineTargetKind kind,
        String repo,
        String workflow,
        String ref,
        String baseUrl,
        String credentialRef,
        String oidcRepositoryId,
        String oidcRepositoryOwnerId,
        boolean active,
        boolean defaultTarget,
        Instant createdAt,
        Instant updatedAt,
        String updatedBy
) {

    /** Default Git branch or ref when none is provided. */
    public static final String DEFAULT_REF = "main";

    /**
     * Validates non-null mandatory domain components and normalizes {@code ref}.
     */
    public PipelineTarget {
        Objects.requireNonNull(name, "name must not be null");
        Objects.requireNonNull(kind, "kind must not be null");
        Objects.requireNonNull(repo, "repo must not be null");
        Objects.requireNonNull(workflow, "workflow must not be null");
        Objects.requireNonNull(credentialRef, "credentialRef must not be null");
        if (ref == null || ref.isBlank()) {
            ref = DEFAULT_REF;
        }
    }
}
