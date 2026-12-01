package ar.edu.utn.frc.tup.p4.grading.adapter.controller.target;

import ar.edu.utn.frc.tup.p4.grading.domain.target.PipelineTargetUpdate;
import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import static ar.edu.utn.frc.tup.p4.grading.adapter.controller.target.PipelineTargetCreateRequest.BASE_URL_MAX_LENGTH;
import static ar.edu.utn.frc.tup.p4.grading.adapter.controller.target.PipelineTargetCreateRequest.CREDENTIAL_REF_MAX_LENGTH;
import static ar.edu.utn.frc.tup.p4.grading.adapter.controller.target.PipelineTargetCreateRequest.CREDENTIAL_REF_PATTERN;
import static ar.edu.utn.frc.tup.p4.grading.adapter.controller.target.PipelineTargetCreateRequest.NAME_MAX_LENGTH;
import static ar.edu.utn.frc.tup.p4.grading.adapter.controller.target.PipelineTargetCreateRequest.OIDC_ID_PATTERN;
import static ar.edu.utn.frc.tup.p4.grading.adapter.controller.target.PipelineTargetCreateRequest.REF_MAX_LENGTH;
import static ar.edu.utn.frc.tup.p4.grading.adapter.controller.target.PipelineTargetCreateRequest.REF_PATTERN;
import static ar.edu.utn.frc.tup.p4.grading.adapter.controller.target.PipelineTargetCreateRequest.REPO_MAX_LENGTH;
import static ar.edu.utn.frc.tup.p4.grading.adapter.controller.target.PipelineTargetCreateRequest.WORKFLOW_MAX_LENGTH;

import ar.edu.utn.frc.tup.p4.shared.TestsScope;

/**
 * HTTP request body for updating an existing execution target (HU-10.1-T2).
 * Does not include {@code kind} and requires {@code active} explicitly.
 *
 * <p>For a {@code GITHUB_ACTIONS} target, {@code oidc_repository_id} and
 * {@code oidc_repository_owner_id}, when sent, must repeat the trusted
 * repository's ids, and {@code repo}, {@code workflow} and {@code ref} must
 * match the trusted OIDC repository. Those rules apply only when one of those
 * fields changes, so an already misconfigured target can still be renamed or
 * deactivated (issue #550).</p>
 */
public record PipelineTargetUpdateRequest(
        @NotBlank @Size(max = NAME_MAX_LENGTH)
        String name,
        @Size(max = REPO_MAX_LENGTH) @Pattern(regexp = TestsScope.REPO_PATTERN)
        String repo,
        @NotBlank @Size(max = WORKFLOW_MAX_LENGTH)
        String workflow,
        @Size(max = REF_MAX_LENGTH) @Pattern(regexp = REF_PATTERN)
        String ref,
        @Size(max = BASE_URL_MAX_LENGTH) @JsonProperty("base_url")
        String baseUrl,
        @NotBlank
        @Size(max = CREDENTIAL_REF_MAX_LENGTH)
        @Pattern(regexp = CREDENTIAL_REF_PATTERN)
        @JsonProperty("credential_ref")
        String credentialRef,
        @Pattern(regexp = OIDC_ID_PATTERN) @JsonProperty("oidc_repository_id")
        String oidcRepositoryId,
        @Pattern(regexp = OIDC_ID_PATTERN)
        @JsonProperty("oidc_repository_owner_id")
        String oidcRepositoryOwnerId,
        @NotNull
        Boolean active
) {

    /**
     * Converts this update request into a domain {@link PipelineTargetUpdate}.
     *
     * @return domain update payload
     */
    public PipelineTargetUpdate toDomain() {
        return new PipelineTargetUpdate(
                name,
                repo,
                workflow,
                ref,
                baseUrl,
                credentialRef,
                oidcRepositoryId,
                oidcRepositoryOwnerId,
                Boolean.TRUE.equals(active));
    }
}
