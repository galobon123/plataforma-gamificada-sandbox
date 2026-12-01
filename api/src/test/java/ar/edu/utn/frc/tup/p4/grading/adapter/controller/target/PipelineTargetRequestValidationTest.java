package ar.edu.utn.frc.tup.p4.grading.adapter.controller.target;

import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Unit tests validating input boundary constraints, sizes and formats for
 * {@link PipelineTargetCreateRequest} and {@link PipelineTargetUpdateRequest}.
 */
class PipelineTargetRequestValidationTest {

    private static final String VALID_NAME = "GitHub Actions Target";
    private static final String VALID_KIND = "GITHUB_ACTIONS";
    private static final String VALID_REPO = "usuario-demo/tpi-grading-pipeline";
    private static final String VALID_WORKFLOW = "grade.yml";
    private static final String VALID_REF = "main";
    private static final String VALID_CREDENTIAL = "env:GITHUB_ACTIONS_TOKEN";

    private static ValidatorFactory factory;
    private static Validator validator;

    @BeforeAll
    static void setUpValidator() {
        factory = Validation.buildDefaultValidatorFactory();
        validator = factory.getValidator();
    }

    @AfterAll
    static void closeValidator() {
        factory.close();
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "   ", "\t"})
    @DisplayName("Create request rejects blank name with violation")
    void createRejectsBlankName(final String blankName) {
        final PipelineTargetCreateRequest request = new PipelineTargetCreateRequest(
                blankName, VALID_KIND, VALID_REPO, VALID_WORKFLOW, VALID_REF,
                null, VALID_CREDENTIAL, null, null, true);

        assertThat(validator.validate(request))
                .anyMatch(v -> v.getPropertyPath().toString().equals("name"));
    }

    @Test
    @DisplayName("Create request rejects oversized name (>100 characters)")
    void createRejectsOversizedName() {
        final String oversized = "a".repeat(101);
        final PipelineTargetCreateRequest request = new PipelineTargetCreateRequest(
                oversized, VALID_KIND, VALID_REPO, VALID_WORKFLOW, VALID_REF,
                null, VALID_CREDENTIAL, null, null, true);

        assertThat(validator.validate(request))
                .anyMatch(v -> v.getPropertyPath().toString().equals("name"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "   "})
    @DisplayName("Create request rejects blank kind")
    void createRejectsBlankKind(final String blankKind) {
        final PipelineTargetCreateRequest request = new PipelineTargetCreateRequest(
                VALID_NAME, blankKind, VALID_REPO, VALID_WORKFLOW, VALID_REF,
                null, VALID_CREDENTIAL, null, null, true);

        assertThat(validator.validate(request))
                .anyMatch(v -> v.getPropertyPath().toString().equals("kind"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"owner/..", "../repo", "owner/.", "./repo", "invalid-repo-without-slash"})
    @DisplayName("Create request rejects invalid repo format or path traversal")
    void createRejectsInvalidRepo(final String repo) {
        final PipelineTargetCreateRequest request = new PipelineTargetCreateRequest(
                VALID_NAME, VALID_KIND, repo, VALID_WORKFLOW, VALID_REF,
                null, VALID_CREDENTIAL, null, null, true);

        assertThat(validator.validate(request))
                .anyMatch(v -> v.getPropertyPath().toString().equals("repo"));
    }

    @Test
    @DisplayName("Create request rejects oversized repo (>200 characters)")
    void createRejectsOversizedRepo() {
        final String oversizedRepo = "owner/" + "a".repeat(195);
        final PipelineTargetCreateRequest request = new PipelineTargetCreateRequest(
                VALID_NAME, VALID_KIND, oversizedRepo, VALID_WORKFLOW, VALID_REF,
                null, VALID_CREDENTIAL, null, null, true);

        assertThat(validator.validate(request))
                .anyMatch(v -> v.getPropertyPath().toString().equals("repo"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "   "})
    @DisplayName("Create request rejects blank workflow")
    void createRejectsBlankWorkflow(final String blankWorkflow) {
        final PipelineTargetCreateRequest request = new PipelineTargetCreateRequest(
                VALID_NAME, VALID_KIND, VALID_REPO, blankWorkflow, VALID_REF,
                null, VALID_CREDENTIAL, null, null, true);

        assertThat(validator.validate(request))
                .anyMatch(v -> v.getPropertyPath().toString().equals("workflow"));
    }

    @Test
    @DisplayName("Create request rejects oversized workflow (>200 characters)")
    void createRejectsOversizedWorkflow() {
        final String oversized = "a".repeat(201);
        final PipelineTargetCreateRequest request = new PipelineTargetCreateRequest(
                VALID_NAME, VALID_KIND, VALID_REPO, oversized, VALID_REF,
                null, VALID_CREDENTIAL, null, null, true);

        assertThat(validator.validate(request))
                .anyMatch(v -> v.getPropertyPath().toString().equals("workflow"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"main", "feature/grading-v1", "release-2.0", "v1.0.0", "HEAD"})
    @DisplayName("Create request accepts safe Git ref names")
    void createAcceptsSafeRefNames(final String ref) {
        final PipelineTargetCreateRequest request = new PipelineTargetCreateRequest(
                VALID_NAME, VALID_KIND, VALID_REPO, VALID_WORKFLOW, ref,
                null, VALID_CREDENTIAL, null, null, true);

        assertThat(validator.validate(request)).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"main branch", "feature;rm", "ref|pipe", "ref`inject`"})
    @DisplayName("Create request rejects unsafe Git ref characters")
    void createRejectsUnsafeRefCharacters(final String unsafeRef) {
        final PipelineTargetCreateRequest request = new PipelineTargetCreateRequest(
                VALID_NAME, VALID_KIND, VALID_REPO, VALID_WORKFLOW, unsafeRef,
                null, VALID_CREDENTIAL, null, null, true);

        assertThat(validator.validate(request))
                .anyMatch(v -> v.getPropertyPath().toString().equals("ref"));
    }

    @Test
    @DisplayName("Create request rejects oversized ref (>100 characters)")
    void createRejectsOversizedRef() {
        final String oversized = "a".repeat(101);
        final PipelineTargetCreateRequest request = new PipelineTargetCreateRequest(
                VALID_NAME, VALID_KIND, VALID_REPO, VALID_WORKFLOW, oversized,
                null, VALID_CREDENTIAL, null, null, true);

        assertThat(validator.validate(request))
                .anyMatch(v -> v.getPropertyPath().toString().equals("ref"));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "ghp_rawtokensecret",
            "token:SECRET",
            "env:a",
            "env:AB",
            "env:lower_case_var",
            "env:VAR-WITH-DASH"
    })
    @DisplayName("Create request rejects non-compliant or raw secret credential_ref")
    void createRejectsNonCompliantCredentialRef(final String invalidCred) {
        final PipelineTargetCreateRequest request = new PipelineTargetCreateRequest(
                VALID_NAME, VALID_KIND, VALID_REPO, VALID_WORKFLOW, VALID_REF,
                null, invalidCred, null, null, true);

        assertThat(validator.validate(request))
                .anyMatch(v -> v.getPropertyPath().toString().equals("credentialRef"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"env:TOKEN", "env:GH_ACTION_ORG_SECRET", "env:T123"})
    @DisplayName("Create request accepts valid env:VAR_NAME credential references")
    void createAcceptsValidCredentialRef(final String validCred) {
        final PipelineTargetCreateRequest request = new PipelineTargetCreateRequest(
                VALID_NAME, VALID_KIND, VALID_REPO, VALID_WORKFLOW, VALID_REF,
                null, validCred, null, null, true);

        assertThat(validator.validate(request)).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"abc", "123456789012345678901", "-1"})
    @DisplayName("Create request rejects invalid numeric OIDC claims")
    void createRejectsInvalidOidcClaims(final String invalidOidc) {
        final PipelineTargetCreateRequest request = new PipelineTargetCreateRequest(
                VALID_NAME, VALID_KIND, VALID_REPO, VALID_WORKFLOW, VALID_REF,
                null, VALID_CREDENTIAL, invalidOidc, "123", true);

        assertThat(validator.validate(request))
                .anyMatch(v -> v.getPropertyPath().toString().equals("oidcRepositoryId"));
    }

    @Test
    @DisplayName("Update request requires active field to be non-null")
    void updateRejectsNullActive() {
        final PipelineTargetUpdateRequest request = new PipelineTargetUpdateRequest(
                VALID_NAME, VALID_REPO, VALID_WORKFLOW, VALID_REF,
                null, VALID_CREDENTIAL, null, null, null);

        assertThat(validator.validate(request))
                .anyMatch(v -> v.getPropertyPath().toString().equals("active"));
    }

    @Test
    @DisplayName("Update request validates repo format and traversal constraints")
    void updateRejectsInvalidRepo() {
        final PipelineTargetUpdateRequest request = new PipelineTargetUpdateRequest(
                VALID_NAME, "owner/..", VALID_WORKFLOW, VALID_REF,
                null, VALID_CREDENTIAL, null, null, true);

        assertThat(validator.validate(request))
                .anyMatch(v -> v.getPropertyPath().toString().equals("repo"));
    }

    @Test
    @DisplayName("Update request rejects raw credential")
    void updateRejectsRawCredential() {
        final PipelineTargetUpdateRequest request = new PipelineTargetUpdateRequest(
                VALID_NAME, VALID_REPO, VALID_WORKFLOW, VALID_REF,
                null, "ghp_12345678901234567890", null, null, true);

        assertThat(validator.validate(request))
                .anyMatch(v -> v.getPropertyPath().toString().equals("credentialRef"));
    }
}
