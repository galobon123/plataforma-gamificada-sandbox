package ar.edu.utn.frc.tup.p4.grading.adapter.controller.target;

import ar.edu.utn.frc.tup.p4.grading.domain.target.PipelineTarget;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.Instant;

/**
 * HTTP wire representation of an execution target (HU-10.1-T2).
 * Never exposes secret values; only {@code credential_ref} and the boolean
 * {@code credential_configured} indicator are returned.
 */
public record PipelineTargetResponse(
        long id,
        String name,
        String kind,
        String repo,
        String workflow,
        String ref,
        @JsonProperty("base_url")
        String baseUrl,
        @JsonProperty("credential_ref")
        String credentialRef,
        @JsonProperty("credential_configured")
        boolean credentialConfigured,
        @JsonProperty("oidc_repository_id")
        String oidcRepositoryId,
        @JsonProperty("oidc_repository_owner_id")
        String oidcRepositoryOwnerId,
        boolean active,
        @JsonProperty("is_default")
        boolean isDefault,
        @JsonProperty("created_at")
        Instant createdAt,
        @JsonProperty("updated_at")
        Instant updatedAt
) {

    /**
     * Maps a domain {@link PipelineTarget} to its HTTP response representation.
     *
     * @param target domain target
     * @param configured whether the referenced credential is configured
     * @return wire response
     */
    public static PipelineTargetResponse from(
            final PipelineTarget target, final boolean configured) {
        return new PipelineTargetResponse(
                target.id(),
                target.name(),
                target.kind().name(),
                target.repo(),
                target.workflow(),
                target.ref(),
                target.baseUrl(),
                target.credentialRef(),
                configured,
                target.oidcRepositoryId(),
                target.oidcRepositoryOwnerId(),
                target.active(),
                target.defaultTarget(),
                target.createdAt(),
                target.updatedAt());
    }
}
