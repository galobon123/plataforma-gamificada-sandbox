package ar.edu.utn.frc.tup.p4.grading.adapter.controller.target;

import ar.edu.utn.frc.tup.p4.grading.adapter.JenkinsTargetAdmission;
import ar.edu.utn.frc.tup.p4.grading.domain.target.PipelineTarget;
import ar.edu.utn.frc.tup.p4.grading.domain.target.PipelineTargetKind;
import ar.edu.utn.frc.tup.p4.shared.TestsScope;
import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * HTTP request body for registering a new execution target (HU-10.1-T2).
 * Never accepts a secret value; {@code credentialRef} holds only an
 * {@code env:VAR_NAME} reference.
 *
 * <p>For a {@code GITHUB_ACTIONS} target, {@code repo}, {@code workflow} and
 * {@code ref} must match the trusted OIDC repository, and
 * {@code oidc_repository_id} / {@code oidc_repository_owner_id}, when sent,
 * must repeat the trusted repository's ids; otherwise the request is rejected
 * with 422 {@code SANDBOX_PIPELINE_TARGET_INVALID} (issue #550).</p>
 */
public record PipelineTargetCreateRequest(
        @NotBlank @Size(max = NAME_MAX_LENGTH)
        String name,
        @NotBlank
        String kind,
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
        Boolean active
) {

    /** Maximum length for target display name. */
    static final int NAME_MAX_LENGTH = 100;

    /** Maximum length for repository identifier. */
    static final int REPO_MAX_LENGTH = 200;

    /** Maximum length for workflow file or job path. */
    static final int WORKFLOW_MAX_LENGTH = 200;

    /** Maximum length for Git branch or ref. */
    static final int REF_MAX_LENGTH = 100;

    /** Maximum length for Jenkins base URL. */
    static final int BASE_URL_MAX_LENGTH = 300;

    /** Maximum length for symbolic credential reference. */
    static final int CREDENTIAL_REF_MAX_LENGTH = 100;

    /** Pattern matching safe Git branch or ref names. */
    static final String REF_PATTERN = "^[A-Za-z0-9._/-]+$";

    /** Pattern matching {@code env:VAR_NAME} credential references. */
    static final String CREDENTIAL_REF_PATTERN =
            "^env:[A-Z][A-Z0-9_]{2,63}$";

    /** Pattern matching numeric GitHub OIDC claim identifiers. */
    static final String OIDC_ID_PATTERN = "^[0-9]{1,20}$";

    /**
     * Converts this request into a draft {@link PipelineTarget}.
     *
     * <p>The repo may only be omitted for JENKINS targets, which store a fixed
     * placeholder. For any other kind a missing repo is a typed 422 naming the
     * {@code repo} field, as the client wrote it, instead of a synthetic
     * {@code repoPresent} flag (issue #465, O4-007).</p>
     *
     * @param parsedKind validated target kind
     * @return draft domain target
     */
    public PipelineTarget toDomain(final PipelineTargetKind parsedKind) {
        final String resolvedRepo = repo != null
                ? repo
                : repoForKindWithoutRepo(parsedKind);
        final boolean resolvedActive = active == null || active;
        return new PipelineTarget(
                null,
                name,
                parsedKind,
                resolvedRepo,
                workflow,
                ref,
                baseUrl,
                credentialRef,
                oidcRepositoryId,
                oidcRepositoryOwnerId,
                resolvedActive,
                false,
                null,
                null,
                null);
    }

    private static String repoForKindWithoutRepo(final PipelineTargetKind kind) {
        if (kind == PipelineTargetKind.JENKINS) {
            return JenkinsTargetAdmission.JENKINS_REPO;
        }
        throw JenkinsTargetAdmission.missingRepo();
    }
}
