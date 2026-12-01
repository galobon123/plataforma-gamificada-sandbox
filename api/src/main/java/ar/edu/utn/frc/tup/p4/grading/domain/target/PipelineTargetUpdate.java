package ar.edu.utn.frc.tup.p4.grading.domain.target;

import java.util.Objects;

/**
 * Mutable attributes for updating an existing {@link PipelineTarget}
 * (HU-10.1-T2). Does not carry {@code id}, {@code kind}, {@code defaultTarget},
 * or audit timestamps.
 *
 * @param name                  unique display name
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
 */
public record PipelineTargetUpdate(
        String name,
        String repo,
        String workflow,
        String ref,
        String baseUrl,
        String credentialRef,
        String oidcRepositoryId,
        String oidcRepositoryOwnerId,
        boolean active
) {

    /**
     * Validates non-null mandatory domain components and normalizes {@code ref}.
     */
    public PipelineTargetUpdate {
        Objects.requireNonNull(name, "name must not be null");
        Objects.requireNonNull(workflow, "workflow must not be null");
        Objects.requireNonNull(credentialRef, "credentialRef must not be null");
        if (ref == null || ref.isBlank()) {
            ref = PipelineTarget.DEFAULT_REF;
        }
    }
}
