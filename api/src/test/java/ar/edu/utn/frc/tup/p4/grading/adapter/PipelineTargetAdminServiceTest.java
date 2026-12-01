package ar.edu.utn.frc.tup.p4.grading.adapter;

import ar.edu.utn.frc.tup.p4.grading.adapter.credentials.PipelineTargetProperties;
import ar.edu.utn.frc.tup.p4.grading.domain.JenkinsTargetRules;
import ar.edu.utn.frc.tup.p4.grading.domain.port.PipelineTargets;
import ar.edu.utn.frc.tup.p4.grading.domain.target.FieldError;
import ar.edu.utn.frc.tup.p4.grading.domain.target.PipelineTarget;
import ar.edu.utn.frc.tup.p4.grading.domain.target.PipelineTargetKind;
import ar.edu.utn.frc.tup.p4.grading.domain.target.PipelineTargetUpdate;
import ar.edu.utn.frc.tup.p4.security.agent.oidc.OidcProperties;
import ar.edu.utn.frc.tup.p4.shared.errors.ApiException;
import ar.edu.utn.frc.tup.p4.shared.errors.ErrorCode;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Unit tests for {@link PipelineTargetAdminService} using an in-memory
 * {@link PipelineTargets} implementation (HU-10.1-T2).
 */
class PipelineTargetAdminServiceTest {

    private static final Instant FIXED_NOW =
            Instant.parse("2026-10-17T03:00:00Z");

    /** Trusted repository the OIDC validator accepts tokens from (issue #550). */
    private static final String TRUSTED_REPO = "usuario-demo/tpi-grading-pipeline";
    private static final String TRUSTED_WORKFLOW = "grade.yml";
    private static final String TRUSTED_REF = "main";
    private static final String TRUSTED_REPO_ID = "88888888";
    private static final String TRUSTED_OWNER_ID = "99999999";

    private InMemoryPipelineTargets store;
    private PipelineTargetAdminService service;

    @BeforeEach
    void setUp() {
        store = new InMemoryPipelineTargets();
        final PipelineTargetProperties props = new PipelineTargetProperties(
                List.of("GITHUB_ACTIONS_", "JENKINS_", "PIPELINE_TARGET_"));
        final Clock clock = Clock.fixed(FIXED_NOW, ZoneOffset.UTC);
        final OidcProperties oidc = new OidcProperties(
                OidcProperties.DEFAULT_ISSUER,
                "sandbox-grader",
                TRUSTED_REPO,
                "refs/heads/" + TRUSTED_REF,
                TRUSTED_REPO + "/.github/workflows/" + TRUSTED_WORKFLOW
                        + "@refs/heads/" + TRUSTED_REF,
                OidcProperties.DEFAULT_CLOCK_SKEW_SECONDS,
                TRUSTED_REPO_ID,
                TRUSTED_OWNER_ID,
                "workflow_dispatch",
                "github-hosted");
        service = new PipelineTargetAdminService(store, props, clock,
                new JenkinsTargetRules(Set.of("ci.example.org"), false), oidc);

        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken("admin-42", "n/a"));

        store.seedDefault(new PipelineTarget(
                1L,
                "GitHub Actions (default)",
                PipelineTargetKind.GITHUB_ACTIONS,
                "usuario-demo/tpi-grading-pipeline",
                "grade.yml",
                "main",
                null,
                "env:GITHUB_ACTIONS_TOKEN",
                null,
                null,
                true,
                true,
                FIXED_NOW.minusSeconds(3600),
                FIXED_NOW.minusSeconds(3600),
                "system"));
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("Creates a target applying default ref, active=true, is_default=false and actor metadata")
    void createsWithDefaults() {
        final PipelineTarget created = service.create(draft(
                "GitHub Actions (organización)",
                PipelineTargetKind.GITHUB_ACTIONS,
                TRUSTED_REPO,
                TRUSTED_WORKFLOW,
                null,
                null,
                "env:GITHUB_ACTIONS_ORG_TOKEN",
                TRUSTED_REPO_ID,
                TRUSTED_OWNER_ID,
                true));

        assertThat(created.id()).isEqualTo(2L);
        assertThat(created.name()).isEqualTo("GitHub Actions (organización)");
        assertThat(created.kind()).isEqualTo(PipelineTargetKind.GITHUB_ACTIONS);
        assertThat(created.ref()).isEqualTo("main");
        assertThat(created.active()).isTrue();
        assertThat(created.defaultTarget()).isFalse();
        assertThat(created.createdAt()).isEqualTo(FIXED_NOW);
        assertThat(created.updatedAt()).isEqualTo(FIXED_NOW);
        assertThat(created.updatedBy()).isEqualTo("admin-42");
    }

    @Test
    @DisplayName("Rejects duplicate target name ignoring case with 409 SANDBOX_PIPELINE_TARGET_NAME_TAKEN")
    void rejectsDuplicateNameIgnoringCase() {
        assertThatThrownBy(() -> service.create(draft(
                "github actions (DEFAULT)",
                PipelineTargetKind.GITHUB_ACTIONS,
                TRUSTED_REPO,
                "grade.yml",
                "main",
                null,
                "env:GITHUB_ACTIONS_TOKEN",
                null,
                null,
                true)))
                .isInstanceOfSatisfying(ApiException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(ex.getCode())
                            .isEqualTo(ErrorCode.SANDBOX_PIPELINE_TARGET_NAME_TAKEN);
                });
    }

    @Test
    @DisplayName("Rejects LOCAL_DOCKER and unknown kinds with 422 SANDBOX_PIPELINE_TARGET_KIND_UNSUPPORTED")
    void rejectsUnsupportedKinds() {
        for (final String unsupported : List.of("LOCAL_DOCKER", "NOPE")) {
            assertThatThrownBy(() -> PipelineTargetAdminService
                    .parseSupportedKind(unsupported))
                    .isInstanceOfSatisfying(ApiException.class, ex -> {
                        assertThat(ex.getStatus())
                                .isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
                        assertThat(ex.getCode()).isEqualTo(
                                ErrorCode.SANDBOX_PIPELINE_TARGET_KIND_UNSUPPORTED);
                        assertThat(ex.getMessage()).doesNotContain(unsupported);
                    });
        }
    }

    @Test
    @DisplayName("Rejects GitHub Actions workflow not ending in .yml or .yaml and non-null base_url")
    void rejectsInvalidGitHubActionsWorkflowAndBaseUrl() {
        assertThatThrownBy(() -> service.create(draft(
                "Invalid workflow",
                PipelineTargetKind.GITHUB_ACTIONS,
                "org/repo",
                "Jenkinsfile",
                "main",
                null,
                "env:GITHUB_ACTIONS_TOKEN",
                null,
                null,
                true)))
                .isInstanceOfSatisfying(ApiException.class, ex -> {
                    assertThat(ex.getStatus())
                            .isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
                    assertThat(ex.getCode())
                            .isEqualTo(ErrorCode.SANDBOX_PIPELINE_TARGET_INVALID);
                });

        assertThatThrownBy(() -> service.create(draft(
                "Invalid base url",
                PipelineTargetKind.GITHUB_ACTIONS,
                "org/repo",
                "grade.yml",
                "main",
                "https://github.example.com",
                "env:GITHUB_ACTIONS_TOKEN",
                null,
                null,
                true)))
                .isInstanceOfSatisfying(ApiException.class, ex -> {
                    assertThat(ex.getStatus())
                            .isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
                    assertThat(ex.getCode())
                            .isEqualTo(ErrorCode.SANDBOX_PIPELINE_TARGET_INVALID);
                });
    }

    @Test
    @DisplayName("Rejects Git ref starting with refs/")
    void rejectsRefStartingWithRefsPrefix() {
        assertThatThrownBy(() -> service.create(draft(
                "Invalid ref",
                PipelineTargetKind.GITHUB_ACTIONS,
                "org/repo",
                "grade.yml",
                "refs/heads/main",
                null,
                "env:GITHUB_ACTIONS_TOKEN",
                null,
                null,
                true)))
                .isInstanceOfSatisfying(ApiException.class, ex -> {
                    assertThat(ex.getStatus())
                            .isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
                    assertThat(ex.getCode())
                            .isEqualTo(ErrorCode.SANDBOX_PIPELINE_TARGET_INVALID);
                });
    }

    @Test
    @DisplayName("Rejects credential reference outside allowed prefixes or with invalid format without echoing value")
    void rejectsDisallowedOrMalformedCredentialReference() {
        assertThatThrownBy(() -> service.create(draft(
                "Disallowed prefix",
                PipelineTargetKind.GITHUB_ACTIONS,
                "org/repo",
                "grade.yml",
                "main",
                null,
                "env:SPRING_DATASOURCE_PASSWORD",
                null,
                null,
                true)))
                .isInstanceOfSatisfying(ApiException.class, ex -> {
                    assertThat(ex.getStatus())
                            .isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
                    assertThat(ex.getCode())
                            .isEqualTo(ErrorCode.SANDBOX_PIPELINE_TARGET_INVALID);
                    assertThat(ex.getMessage())
                            .doesNotContain("SPRING_DATASOURCE_PASSWORD");
                });

        assertThatThrownBy(() -> service.create(draft(
                "Raw token pasted by mistake",
                PipelineTargetKind.GITHUB_ACTIONS,
                "org/repo",
                "grade.yml",
                "main",
                null,
                "ghp_secretTokenValue123",
                null,
                null,
                true)))
                .isInstanceOfSatisfying(ApiException.class, ex -> {
                    assertThat(ex.getStatus())
                            .isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
                    assertThat(ex.getCode())
                            .isEqualTo(ErrorCode.SANDBOX_PIPELINE_TARGET_INVALID);
                    assertThat(ex.getMessage())
                            .doesNotContain("ghp_secretTokenValue123");
                });
    }

    @Test
    @DisplayName("Marking an active target as default clears previous default and leaves exactly one default")
    void markDefaultMovesFlagAndLeavesSingleDefault() {
        final PipelineTarget second = service.create(draft(
                "Secondary Actions",
                PipelineTargetKind.GITHUB_ACTIONS,
                TRUSTED_REPO,
                "grade.yml",
                "main",
                null,
                "env:GITHUB_ACTIONS_ORG_TOKEN",
                null,
                null,
                true));

        final PipelineTarget promoted = service.markDefault(second.id());

        assertThat(promoted.defaultTarget()).isTrue();
        assertThat(promoted.updatedBy()).isEqualTo("admin-42");
        assertThat(service.getById(1L).defaultTarget()).isFalse();
        assertThat(service.findAll())
                .filteredOn(PipelineTarget::defaultTarget)
                .extracting(PipelineTarget::id)
                .containsExactly(second.id());

        final PipelineTarget idempotent = service.markDefault(second.id());
        assertThat(idempotent.defaultTarget()).isTrue();
    }

    @Test
    @DisplayName("Deactivating or deleting the default target fails with 409 SANDBOX_PIPELINE_TARGET_DEFAULT_PROTECTED")
    void deactivatingOrDeletingDefaultTargetIsProtected() {
        assertThatThrownBy(() -> service.update(1L, new PipelineTargetUpdate(
                "GitHub Actions (default)",
                "usuario-demo/tpi-grading-pipeline",
                "grade.yml",
                "main",
                null,
                "env:GITHUB_ACTIONS_TOKEN",
                null,
                null,
                false)))
                .isInstanceOfSatisfying(ApiException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(ex.getCode()).isEqualTo(
                            ErrorCode.SANDBOX_PIPELINE_TARGET_DEFAULT_PROTECTED);
                });

        assertThatThrownBy(() -> service.delete(1L))
                .isInstanceOfSatisfying(ApiException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(ex.getCode()).isEqualTo(
                            ErrorCode.SANDBOX_PIPELINE_TARGET_DEFAULT_PROTECTED);
                });
    }

    @Test
    @DisplayName("Marking an inactive target as default fails with 422 SANDBOX_PIPELINE_TARGET_INVALID")
    void markingInactiveTargetAsDefaultFails() {
        final PipelineTarget inactive = service.create(draft(
                "Inactive Actions",
                PipelineTargetKind.GITHUB_ACTIONS,
                TRUSTED_REPO,
                "grade.yml",
                "main",
                null,
                "env:GITHUB_ACTIONS_ORG_TOKEN",
                null,
                null,
                false));

        assertThatThrownBy(() -> service.markDefault(inactive.id()))
                .isInstanceOfSatisfying(ApiException.class, ex -> {
                    assertThat(ex.getStatus())
                            .isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
                    assertThat(ex.getCode())
                            .isEqualTo(ErrorCode.SANDBOX_PIPELINE_TARGET_INVALID);
                });
    }

    @Test
    @DisplayName("Deleting a referenced target translates FK violation to 409 SANDBOX_PIPELINE_TARGET_IN_USE")
    void deleteWithForeignKeyViolationReturnsInUse() {
        final PipelineTarget second = service.create(draft(
                "Referenced Actions",
                PipelineTargetKind.GITHUB_ACTIONS,
                TRUSTED_REPO,
                "grade.yml",
                "main",
                null,
                "env:GITHUB_ACTIONS_ORG_TOKEN",
                null,
                null,
                true));
        store.failNextDeleteWithFkViolation();

        assertThatThrownBy(() -> service.delete(second.id()))
                .isInstanceOfSatisfying(ApiException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(ex.getCode())
                            .isEqualTo(ErrorCode.SANDBOX_PIPELINE_TARGET_IN_USE);
                });
    }

    private static PipelineTarget github(final String name, final String repo, final String workflow,
                                         final String ref, final String oidcRepoId, final String oidcOwnerId) {
        return draft(name, PipelineTargetKind.GITHUB_ACTIONS, repo, workflow, ref, null,
                "env:GITHUB_ACTIONS_ORG_TOKEN", oidcRepoId, oidcOwnerId, true);
    }

    private void assertRejectedOnCreate(final PipelineTarget target, final String expectedMessage) {
        final List<PipelineTarget> before = store.findAll();
        assertThatThrownBy(() -> service.create(target)).isInstanceOfSatisfying(ApiException.class, ex -> {
            assertThat(ex.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
            assertThat(ex.getCode()).isEqualTo(ErrorCode.SANDBOX_PIPELINE_TARGET_INVALID);
            assertThat(ex.getMessage()).isEqualTo(expectedMessage);
        });
        assertThat(store.findAll()).isEqualTo(before);
    }

    @Test
    @DisplayName("Creates a GitHub Actions target that matches the trusted OIDC repository, ref, workflow and ids")
    void createsGitHubTargetMatchingTrustedRepository() {
        final PipelineTarget created = service.create(github("Trusted Actions", TRUSTED_REPO,
                TRUSTED_WORKFLOW, TRUSTED_REF, TRUSTED_REPO_ID, TRUSTED_OWNER_ID));

        assertThat(created.id()).isNotNull();
        assertThat(service.getById(created.id()).repo()).isEqualTo(TRUSTED_REPO);
        assertThat(created.oidcRepositoryId()).isEqualTo(TRUSTED_REPO_ID);
        assertThat(created.oidcRepositoryOwnerId()).isEqualTo(TRUSTED_OWNER_ID);
    }

    @Test
    @DisplayName("Rejects a GitHub Actions target whose repo differs from the trusted OIDC repository with 422")
    void rejectsGitHubTargetWithUntrustedRepo() {
        assertRejectedOnCreate(github("Other repo", "2026-P4-BE/tpi-grading-pipeline", TRUSTED_WORKFLOW,
                TRUSTED_REF, null, null), "GitHub Actions repo does not match the trusted OIDC repository");
    }

    @Test
    @DisplayName("Rejects a GitHub Actions target whose ref differs from the trusted OIDC ref with 422")
    void rejectsGitHubTargetWithUntrustedRef() {
        assertRejectedOnCreate(github("Other ref", TRUSTED_REPO, TRUSTED_WORKFLOW, "develop", null, null),
                "GitHub Actions ref does not match the trusted OIDC ref");
    }

    @Test
    @DisplayName("Rejects a GitHub Actions target whose workflow differs from the trusted OIDC workflow with 422")
    void rejectsGitHubTargetWithUntrustedWorkflow() {
        assertRejectedOnCreate(github("Other workflow", TRUSTED_REPO, "grade.yaml", TRUSTED_REF, null, null),
                "GitHub Actions workflow does not match the trusted OIDC job workflow");
    }

    @Test
    @DisplayName("Rejects a GitHub Actions target whose oidc_repository_id differs from the trusted one with 422")
    void rejectsGitHubTargetWithUntrustedRepositoryId() {
        assertRejectedOnCreate(github("Other repo id", TRUSTED_REPO, TRUSTED_WORKFLOW, TRUSTED_REF,
                "123456789", TRUSTED_OWNER_ID),
                "oidc_repository_id does not match the trusted OIDC repository id");
    }

    @Test
    @DisplayName("Rejects a GitHub Actions target whose oidc_repository_owner_id differs from the trusted one with 422")
    void rejectsGitHubTargetWithUntrustedRepositoryOwnerId() {
        assertRejectedOnCreate(github("Other owner id", TRUSTED_REPO, TRUSTED_WORKFLOW, TRUSTED_REF,
                TRUSTED_REPO_ID, "987654321"),
                "oidc_repository_owner_id does not match the trusted OIDC repository owner id");
    }

    @Test
    @DisplayName("Existing workflow suffix check keeps priority and message over the trusted repository check")
    void workflowSuffixCheckKeepsPriority() {
        assertRejectedOnCreate(github("Bad suffix", "org/repo", "Jenkinsfile", TRUSTED_REF, null, null),
                "GitHub Actions workflow must end in .yml or .yaml");
    }

    @Test
    @DisplayName("Updating a GitHub Actions target to an untrusted repo is rejected with 422 and nothing changes")
    void rejectsUpdateToUntrustedRepo() {
        final PipelineTarget before = service.getById(1L);

        assertThatThrownBy(() -> service.update(1L, new PipelineTargetUpdate("GitHub Actions (default)",
                "2026-P4-BE/tpi-grading-pipeline", TRUSTED_WORKFLOW, TRUSTED_REF, null,
                "env:GITHUB_ACTIONS_TOKEN", null, null, true)))
                .isInstanceOfSatisfying(ApiException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
                    assertThat(ex.getCode()).isEqualTo(ErrorCode.SANDBOX_PIPELINE_TARGET_INVALID);
                    assertThat(ex.getMessage())
                            .isEqualTo("GitHub Actions repo does not match the trusted OIDC repository");
                });
        assertThat(service.getById(1L)).isEqualTo(before);
    }

    @Test
    @DisplayName("An already misconfigured GitHub Actions target can still be renamed and deactivated")
    void misconfiguredTargetCanBeRenamedAndDeactivated() {
        store.seedDefault(new PipelineTarget(7L, "Legacy org target", PipelineTargetKind.GITHUB_ACTIONS,
                "2026-P4-BE/tpi-grading-pipeline", "grade.yaml", "develop", null,
                "env:GITHUB_ACTIONS_ORG_TOKEN", "123456789", "987654321", true, false,
                FIXED_NOW.minusSeconds(60), FIXED_NOW.minusSeconds(60), "system"));

        final PipelineTarget updated = service.update(7L, new PipelineTargetUpdate("Legacy org target (off)",
                "2026-P4-BE/tpi-grading-pipeline", "grade.yaml", "develop", null,
                "env:GITHUB_ACTIONS_ORG_TOKEN", "123456789", "987654321", false));

        assertThat(updated.name()).isEqualTo("Legacy org target (off)");
        assertThat(updated.active()).isFalse();
        assertThat(service.getById(7L).active()).isFalse();
    }

    private PipelineTarget jenkins(final String repo, final String ref, final String baseUrl,
                                   final String workflow, final String credentialRef) {
        return draft("Jenkins CI", PipelineTargetKind.JENKINS, repo, workflow, ref, baseUrl, credentialRef,
                null, null, true);
    }

    private static List<String> fieldCodes(final ApiException ex) {
        final List<?> errors = (List<?>) ex.getParams().get("errors");
        return errors.stream().map(e -> ((FieldError) e).field() + ":" + ((FieldError) e).code()).toList();
    }

    @Test
    @DisplayName("Registers a JENKINS target: ref is fixed to '-', the repo placeholder is kept and no secret is stored")
    void registersJenkinsTarget() {
        final PipelineTarget created = service.create(jenkins("jenkins/jenkins", "main",
                "https://ci.example.org", "folder/grade", "env:JENKINS_TOKEN"));

        assertThat(created.kind()).isEqualTo(PipelineTargetKind.JENKINS);
        assertThat(created.ref()).isEqualTo("-");
        assertThat(created.repo()).isEqualTo("jenkins/jenkins");
        assertThat(created.baseUrl()).isEqualTo("https://ci.example.org");
        assertThat(created.credentialRef()).isEqualTo("env:JENKINS_TOKEN");
    }

    @Test
    @DisplayName("Rejects an invalid JENKINS target with 422 SANDBOX_PIPELINE_TARGET_INVALID and field errors")
    void rejectsInvalidJenkinsTargets() {
        assertJenkinsRejected(jenkins("jenkins/jenkins", "-", "http://ci.example.org", "grade",
                "env:JENKINS_TOKEN"), "base_url:JENKINS_URL_INVALID");
        assertJenkinsRejected(jenkins("jenkins/jenkins", "-", "https://evil.example.com", "grade",
                "env:JENKINS_TOKEN"), "base_url:JENKINS_HOST_NOT_ALLOWED");
        assertJenkinsRejected(jenkins("jenkins/jenkins", "-", "https://ci.example.org", "a/../b",
                "env:JENKINS_TOKEN"), "workflow:JENKINS_JOB_INVALID");
        assertJenkinsRejected(jenkins("jenkins/jenkins", "-", "https://ci.example.org", "grade", " "),
                "credential_ref:CREDENTIAL_REF_REQUIRED");
        assertJenkinsRejected(jenkins("org/other", "-", "https://ci.example.org", "grade",
                "env:JENKINS_TOKEN"), "repo:JENKINS_REPO_NOT_ALLOWED");
    }

    private void assertJenkinsRejected(final PipelineTarget target, final String expected) {
        assertThatThrownBy(() -> service.create(target)).isInstanceOfSatisfying(ApiException.class, ex -> {
            assertThat(ex.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
            assertThat(ex.getCode()).isEqualTo(ErrorCode.SANDBOX_PIPELINE_TARGET_INVALID);
            assertThat(fieldCodes(ex)).containsExactly(expected);
        });
    }

    @Test
    @DisplayName("Updates a JENKINS target validating the same rules and allowing the repo to be omitted")
    void updatesJenkinsTarget() {
        final PipelineTarget created = service.create(jenkins("jenkins/jenkins", "-",
                "https://ci.example.org", "grade", "env:JENKINS_TOKEN"));

        final PipelineTarget updated = service.update(created.id(), new PipelineTargetUpdate("Jenkins CI", null,
                "folder/grade2", "main", "https://ci.example.org", "env:JENKINS_TOKEN", null, null, true));
        assertThat(updated.workflow()).isEqualTo("folder/grade2");
        assertThat(updated.repo()).isEqualTo("jenkins/jenkins");
        assertThat(updated.ref()).isEqualTo("-");

        assertThatThrownBy(() -> service.update(created.id(), new PipelineTargetUpdate("Jenkins CI", null,
                "grade", "-", "http://ci.example.org", "env:JENKINS_TOKEN", null, null, true)))
                .isInstanceOfSatisfying(ApiException.class,
                        ex -> assertThat(fieldCodes(ex)).containsExactly("base_url:JENKINS_URL_INVALID"));
    }

    @Test
    @DisplayName("A GITHUB_ACTIONS update without repo is rejected with 422")
    void githubActionsStillRequiresRepo() {
        assertThatThrownBy(() -> service.update(1L, new PipelineTargetUpdate("GitHub Actions (default)", null,
                "grade.yml", "main", null, "env:GITHUB_ACTIONS_TOKEN", null, null, true)))
                .isInstanceOfSatisfying(ApiException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
                    assertThat(ex.getCode()).isEqualTo(ErrorCode.SANDBOX_PIPELINE_TARGET_INVALID);
                });
    }

    private static PipelineTarget draft(
            final String name,
            final PipelineTargetKind kind,
            final String repo,
            final String workflow,
            final String ref,
            final String baseUrl,
            final String credentialRef,
            final String oidcRepoId,
            final String oidcOwnerId,
            final boolean active) {
        return new PipelineTarget(
                null,
                name,
                kind,
                repo,
                workflow,
                ref,
                baseUrl,
                credentialRef,
                oidcRepoId,
                oidcOwnerId,
                active,
                false,
                null,
                null,
                null);
    }

    /**
     * In-memory implementation of {@link PipelineTargets} for unit testing.
     */
    private static final class InMemoryPipelineTargets
            implements PipelineTargets {

        private final Map<Long, PipelineTarget> rows = new LinkedHashMap<>();
        private final AtomicLong seq = new AtomicLong(1L);
        private boolean failNextDelete;

        void seedDefault(final PipelineTarget seed) {
            rows.put(seed.id(), seed);
            seq.set(Math.max(seq.get(), seed.id()));
        }

        void failNextDeleteWithFkViolation() {
            this.failNextDelete = true;
        }

        @Override
        public List<PipelineTarget> findAll() {
            return rows.values().stream()
                    .sorted(Comparator.comparingLong(PipelineTarget::id))
                    .toList();
        }

        @Override
        public Optional<PipelineTarget> findById(final long id) {
            return Optional.ofNullable(rows.get(id));
        }

        @Override
        public Optional<PipelineTarget> findByJobId(final long jobId) {
            return Optional.empty();
        }

        @Override
        public Optional<PipelineTarget> findByNameIgnoreCase(
                final String name) {
            return rows.values().stream()
                    .filter(t -> t.name().equalsIgnoreCase(name))
                    .findFirst();
        }

        @Override
        public Optional<PipelineTarget> findDefault() {
            return rows.values().stream()
                    .filter(PipelineTarget::defaultTarget)
                    .findFirst();
        }

        @Override
        public PipelineTarget save(final PipelineTarget target) {
            final Long id = target.id() != null
                    ? target.id()
                    : seq.incrementAndGet();
            final PipelineTarget persisted = new PipelineTarget(
                    id,
                    target.name(),
                    target.kind(),
                    target.repo(),
                    target.workflow(),
                    target.ref(),
                    target.baseUrl(),
                    target.credentialRef(),
                    target.oidcRepositoryId(),
                    target.oidcRepositoryOwnerId(),
                    target.active(),
                    target.defaultTarget(),
                    target.createdAt(),
                    target.updatedAt(),
                    target.updatedBy());
            rows.put(id, persisted);
            return persisted;
        }

        @Override
        public void clearDefaultTarget() {
            rows.replaceAll((id, current) -> current.defaultTarget()
                    ? new PipelineTarget(
                            current.id(),
                            current.name(),
                            current.kind(),
                            current.repo(),
                            current.workflow(),
                            current.ref(),
                            current.baseUrl(),
                            current.credentialRef(),
                            current.oidcRepositoryId(),
                            current.oidcRepositoryOwnerId(),
                            current.active(),
                            false,
                            current.createdAt(),
                            current.updatedAt(),
                            current.updatedBy())
                    : current);
        }

        @Override
        public void deleteById(final long id) {
            if (failNextDelete) {
                failNextDelete = false;
                throw new DataIntegrityViolationException("fk_pipeline_target");
            }
            rows.remove(id);
        }
    }
}
