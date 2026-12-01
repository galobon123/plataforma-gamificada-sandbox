package ar.edu.utn.frc.tup.p4.grading.adapter;

import ar.edu.utn.frc.tup.p4.grading.adapter.credentials.PipelineTargetProperties;
import ar.edu.utn.frc.tup.p4.grading.domain.JenkinsTargetRules;
import ar.edu.utn.frc.tup.p4.grading.domain.port.PipelineTargets;
import ar.edu.utn.frc.tup.p4.grading.domain.target.CredentialRef;
import ar.edu.utn.frc.tup.p4.grading.domain.target.PipelineTarget;
import ar.edu.utn.frc.tup.p4.grading.domain.target.PipelineTargetKind;
import ar.edu.utn.frc.tup.p4.grading.domain.target.PipelineTargetUpdate;
import ar.edu.utn.frc.tup.p4.security.agent.oidc.OidcProperties;
import ar.edu.utn.frc.tup.p4.shared.errors.ApiException;
import ar.edu.utn.frc.tup.p4.shared.errors.ErrorCode;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Application service orchestrating administrative operations on
 * {@link PipelineTarget} records (HU-10.1-T2).
 */
@Service
@Transactional
public class PipelineTargetAdminService {

    /**
     * Execution target kinds currently enabled for registration (HU-10.1-T2).
     * Today it matches every {@link PipelineTargetKind}; it is the gate to
     * enable a newly declared kind for registration only once it is ready.
     */
    public static final Set<PipelineTargetKind> SUPPORTED_KINDS =
            Set.of(PipelineTargetKind.GITHUB_ACTIONS, PipelineTargetKind.JENKINS);

    /** Logger for structured audit events (never logs secret values). */
    private static final Logger LOGGER =
            LoggerFactory.getLogger(PipelineTargetAdminService.class);

    /** Parameter key for target id in problem details. */
    private static final String TARGET_ID_PARAM = "targetId";

    /** Audit log message template. */
    private static final String AUDIT_LOG_FORMAT =
            "pipeline_target {} id={} by={}";

    /** YAML extension required for GitHub Actions workflows. */
    private static final String YML_SUFFIX = ".yml";

    /** Alternate YAML extension allowed for GitHub Actions workflows. */
    private static final String YAML_SUFFIX = ".yaml";

    /** Forbidden Git ref prefix for GitHub Actions dispatch. */
    private static final String REFS_PREFIX = "refs/";

    /** Branch ref prefix GitHub puts in the OIDC {@code ref} claim. */
    private static final String BRANCH_REF_PREFIX = "refs/heads/";

    /** Path between repository and workflow file in {@code job_workflow_ref}. */
    private static final String WORKFLOWS_PATH = "/.github/workflows/";

    /** Output port for reading and persisting execution targets. */
    private final PipelineTargets targets;

    /** Configuration properties holding allowed credential prefixes. */
    private final PipelineTargetProperties properties;

    /** Clock used to stamp {@code created_at} and {@code updated_at}. */
    private final Clock clock;

    /** Admission of JENKINS targets. */
    private final JenkinsTargetAdmission jenkins;

    /**
     * Trusted GitHub OIDC claims: the same source {@code OidcTokenValidator}
     * checks agent tokens against (issue #550).
     */
    private final OidcProperties oidc;

    /**
     * Creates the administrative service with required collaborators.
     *
     * @param pipelineTargets target persistence port
     * @param targetProperties pipeline target configuration properties
     * @param timeSource application clock
     * @param jenkinsTargetRules registration rules of JENKINS targets
     * @param oidcProperties trusted GitHub OIDC claims
     */
    public PipelineTargetAdminService(
            final PipelineTargets pipelineTargets,
            final PipelineTargetProperties targetProperties,
            final Clock timeSource,
            final JenkinsTargetRules jenkinsTargetRules,
            final OidcProperties oidcProperties) {
        this.targets = Objects.requireNonNull(
                pipelineTargets, "pipelineTargets");
        this.properties = Objects.requireNonNull(
                targetProperties, "targetProperties");
        this.clock = Objects.requireNonNull(timeSource, "timeSource");
        this.jenkins = new JenkinsTargetAdmission(
                Objects.requireNonNull(jenkinsTargetRules, "jenkinsTargetRules"));
        this.oidc = Objects.requireNonNull(oidcProperties, "oidcProperties");
    }

    /**
     * Lists all registered execution targets ordered by id ascending.
     *
     * @return immutable list of targets
     */
    @Transactional(readOnly = true)
    public List<PipelineTarget> findAll() {
        return targets.findAll();
    }

    /**
     * Retrieves an execution target by its primary key.
     *
     * @param id target identifier
     * @return matching target
     * @throws ApiException with 404 when the target does not exist
     */
    @Transactional(readOnly = true)
    public PipelineTarget getById(final long id) {
        return targets.findById(id)
                .orElseThrow(() -> new ApiException(
                        HttpStatus.NOT_FOUND,
                        ErrorCode.SANDBOX_PIPELINE_TARGET_NOT_FOUND,
                        "Pipeline target not found: " + id,
                        null,
                        Map.of(TARGET_ID_PARAM, id)));
    }

    /**
     * Parses and validates that {@code rawKind} is an enabled
     * {@link PipelineTargetKind}.
     *
     * @param rawKind raw kind string
     * @return validated kind
     * @throws ApiException with 422 when the kind is unknown or unsupported
     */
    public static PipelineTargetKind parseSupportedKind(final String rawKind) {
        if (rawKind != null) {
            try {
                final PipelineTargetKind parsed =
                        PipelineTargetKind.valueOf(rawKind);
                if (SUPPORTED_KINDS.contains(parsed)) {
                    return parsed;
                }
            } catch (final IllegalArgumentException ex) {
                throw apiError(
                        HttpStatus.UNPROCESSABLE_ENTITY,
                        ErrorCode.SANDBOX_PIPELINE_TARGET_KIND_UNSUPPORTED,
                        "Pipeline target kind is not supported",
                        ex);
            }
        }
        throw apiError(
                HttpStatus.UNPROCESSABLE_ENTITY,
                ErrorCode.SANDBOX_PIPELINE_TARGET_KIND_UNSUPPORTED,
                "Pipeline target kind is not supported",
                null);
    }

    /**
     * Registers a new non-default execution target.
     *
     * @param draft target attributes to create
     * @return persisted target
     */
    public PipelineTarget create(final PipelineTarget draft) {
        Objects.requireNonNull(draft, "draft");
        if (!SUPPORTED_KINDS.contains(draft.kind())) {
            throw apiError(
                    HttpStatus.UNPROCESSABLE_ENTITY,
                    ErrorCode.SANDBOX_PIPELINE_TARGET_KIND_UNSUPPORTED,
                    "Pipeline target kind is not supported",
                    null);
        }
        validateAndEnsureAvailable(draft, null);

        final Instant now = Instant.now(clock);
        final String actor = currentActor();
        final PipelineTarget candidate = new PipelineTarget(
                null,
                draft.name(),
                draft.kind(),
                draft.repo(),
                draft.workflow(),
                jenkins.ref(draft.kind(), draft.ref()),
                draft.baseUrl(),
                draft.credentialRef(),
                draft.oidcRepositoryId(),
                draft.oidcRepositoryOwnerId(),
                draft.active(),
                false,
                now,
                now,
                actor);

        try {
            final PipelineTarget saved = targets.save(candidate);
            LOGGER.info(AUDIT_LOG_FORMAT, "created", saved.id(), actor);
            return saved;
        } catch (final DataIntegrityViolationException ex) {
            throw apiError(
                    HttpStatus.CONFLICT,
                    ErrorCode.SANDBOX_PIPELINE_TARGET_NAME_TAKEN,
                    "Pipeline target name is already taken",
                    ex);
        }
    }

    /**
     * Updates an existing execution target, preserving its kind and default
     * status.
     *
     * @param id target identifier
     * @param draft updated attributes
     * @return persisted updated target
     */
    public PipelineTarget update(
            final long id, final PipelineTargetUpdate draft) {
        Objects.requireNonNull(draft, "draft");
        final PipelineTarget existing = getById(id);
        if (existing.defaultTarget() && !draft.active()) {
            throw apiError(
                    HttpStatus.CONFLICT,
                    ErrorCode.SANDBOX_PIPELINE_TARGET_DEFAULT_PROTECTED,
                    "Default pipeline target cannot be deactivated",
                    null);
        }

        final Instant now = Instant.now(clock);
        final String actor = currentActor();
        final PipelineTarget updated = new PipelineTarget(
                existing.id(),
                draft.name(),
                existing.kind(),
                jenkins.repo(existing.kind(), draft.repo()),
                draft.workflow(),
                jenkins.ref(existing.kind(), draft.ref()),
                draft.baseUrl(),
                draft.credentialRef(),
                draft.oidcRepositoryId(),
                draft.oidcRepositoryOwnerId(),
                draft.active(),
                existing.defaultTarget(),
                existing.createdAt(),
                now,
                actor);

        validateAndEnsureAvailable(updated, existing);

        try {
            final PipelineTarget saved = targets.save(updated);
            LOGGER.info(AUDIT_LOG_FORMAT, "updated", saved.id(), actor);
            return saved;
        } catch (final DataIntegrityViolationException ex) {
            throw apiError(
                    HttpStatus.CONFLICT,
                    ErrorCode.SANDBOX_PIPELINE_TARGET_NAME_TAKEN,
                    "Pipeline target name is already taken",
                    ex);
        }
    }

    /**
     * Marks an active execution target as the single platform default in a
     * single transaction. Idempotent if the target is already the default.
     *
     * @param id target identifier
     * @return updated default target
     */
    public PipelineTarget markDefault(final long id) {
        final PipelineTarget existing = getById(id);
        if (!existing.active()) {
            throw apiError(
                    HttpStatus.UNPROCESSABLE_ENTITY,
                    ErrorCode.SANDBOX_PIPELINE_TARGET_INVALID,
                    "Inactive pipeline target cannot be marked as default",
                    null);
        }
        if (existing.defaultTarget()) {
            return existing;
        }

        final Instant now = Instant.now(clock);
        final String actor = currentActor();
        final PipelineTarget promoted = new PipelineTarget(
                existing.id(),
                existing.name(),
                existing.kind(),
                existing.repo(),
                existing.workflow(),
                existing.ref(),
                existing.baseUrl(),
                existing.credentialRef(),
                existing.oidcRepositoryId(),
                existing.oidcRepositoryOwnerId(),
                true,
                true,
                existing.createdAt(),
                now,
                actor);

        try {
            targets.clearDefaultTarget();
            final PipelineTarget saved = targets.save(promoted);
            LOGGER.info(AUDIT_LOG_FORMAT, "default_changed", saved.id(), actor);
            return saved;
        } catch (final DataIntegrityViolationException ex) {
            throw apiError(
                    HttpStatus.CONFLICT,
                    ErrorCode.SANDBOX_PIPELINE_TARGET_CONFLICT,
                    "Concurrent default pipeline target change detected",
                    ex);
        }
    }

    /**
     * Deletes a non-default execution target when not referenced by any job
     * or challenge assignment.
     *
     * @param id target identifier
     */
    public void delete(final long id) {
        final PipelineTarget existing = getById(id);
        if (existing.defaultTarget()) {
            throw apiError(
                    HttpStatus.CONFLICT,
                    ErrorCode.SANDBOX_PIPELINE_TARGET_DEFAULT_PROTECTED,
                    "Default pipeline target cannot be deleted",
                    null);
        }
        final String actor = currentActor();
        try {
            targets.deleteById(id);
            LOGGER.info(AUDIT_LOG_FORMAT, "deleted", id, actor);
        } catch (final DataIntegrityViolationException ex) {
            throw apiError(
                    HttpStatus.CONFLICT,
                    ErrorCode.SANDBOX_PIPELINE_TARGET_IN_USE,
                    "Pipeline target is referenced and cannot be deleted",
                    ex);
        }
    }

    /**
     * Validates {@code target} and checks that its name is free.
     *
     * @param target candidate target
     * @param previous persisted row being updated, or {@code null} on create
     */
    private void validateAndEnsureAvailable(
            final PipelineTarget target, final PipelineTarget previous) {
        final Long currentId = previous == null ? null : previous.id();
        if (target.kind() == PipelineTargetKind.JENKINS) {
            jenkins.validate(target);
        }
        if (target.kind() == PipelineTargetKind.GITHUB_ACTIONS) {
            final String wf = target.workflow();
            if (!wf.endsWith(YML_SUFFIX) && !wf.endsWith(YAML_SUFFIX)) {
                throw apiError(
                        HttpStatus.UNPROCESSABLE_ENTITY,
                        ErrorCode.SANDBOX_PIPELINE_TARGET_INVALID,
                        "GitHub Actions workflow must end in .yml or .yaml",
                        null);
            }
            if (target.baseUrl() != null) {
                throw apiError(
                        HttpStatus.UNPROCESSABLE_ENTITY,
                        ErrorCode.SANDBOX_PIPELINE_TARGET_INVALID,
                        "GitHub Actions target must not specify base_url",
                        null);
            }
            if (target.ref().startsWith(REFS_PREFIX)) {
                throw apiError(
                        HttpStatus.UNPROCESSABLE_ENTITY,
                        ErrorCode.SANDBOX_PIPELINE_TARGET_INVALID,
                        "Git ref must not start with refs/",
                        null);
            }
        }
        final CredentialRef parsed;
        try {
            parsed = CredentialRef.parse(target.credentialRef());
        } catch (final IllegalArgumentException ex) {
            throw apiError(
                    HttpStatus.UNPROCESSABLE_ENTITY,
                    ErrorCode.SANDBOX_PIPELINE_TARGET_INVALID,
                    "Credential reference format is invalid",
                    ex);
        }
        final boolean allowedPrefix = properties.allowedCredentialPrefixes()
                .stream()
                .anyMatch(parsed.name()::startsWith);
        if (!allowedPrefix) {
            throw apiError(
                    HttpStatus.UNPROCESSABLE_ENTITY,
                    ErrorCode.SANDBOX_PIPELINE_TARGET_INVALID,
                    "Credential reference prefix is not allowed",
                    null);
        }
        ensureTrustedWhenBindingChanged(target, previous);
        final Optional<PipelineTarget> existing =
                targets.findByNameIgnoreCase(target.name());
        if (existing.isPresent()
                && !Objects.equals(existing.get().id(), currentId)) {
            throw apiError(
                    HttpStatus.CONFLICT,
                    ErrorCode.SANDBOX_PIPELINE_TARGET_NAME_TAKEN,
                    "Pipeline target name is already taken",
                    null);
        }
    }

    /**
     * Applies the trusted OIDC repository rules to a GitHub Actions target on
     * create, and on update only when its trust binding changed (issue #550).
     *
     * @param target candidate target
     * @param previous persisted row, or {@code null} on create
     */
    private void ensureTrustedWhenBindingChanged(
            final PipelineTarget target, final PipelineTarget previous) {
        if (target.kind() == PipelineTargetKind.GITHUB_ACTIONS
                && trustBindingChanged(target, previous)) {
            ensureMatchesTrustedRepository(target);
        }
    }

    /**
     * Tells whether the fields that bind a target to the trusted OIDC
     * repository changed. Updates that leave them untouched (renaming,
     * deactivating) stay possible on an already misconfigured target.
     *
     * @param target candidate target
     * @param previous persisted row, or {@code null} on create
     * @return {@code true} on create or when kind, repo, workflow, ref or an
     *         OIDC id changed
     */
    private static boolean trustBindingChanged(
            final PipelineTarget target, final PipelineTarget previous) {
        return previous == null
                || previous.kind() != target.kind()
                || !Objects.equals(previous.repo(), target.repo())
                || !Objects.equals(previous.workflow(), target.workflow())
                || !Objects.equals(previous.ref(), target.ref())
                || !Objects.equals(previous.oidcRepositoryId(),
                        target.oidcRepositoryId())
                || !Objects.equals(previous.oidcRepositoryOwnerId(),
                        target.oidcRepositoryOwnerId());
    }

    /**
     * Rejects a GitHub Actions target whose agent tokens would never pass
     * {@code OidcTokenValidator}: the same exact comparisons against the same
     * {@link OidcProperties} (issue #550). Messages name the field only and
     * never echo configured values.
     *
     * @param target GitHub Actions target to check
     */
    private void ensureMatchesTrustedRepository(final PipelineTarget target) {
        if (!Objects.equals(oidc.expectedRepository(), target.repo())) {
            throw invalidTarget(
                    "GitHub Actions repo does not match the trusted OIDC repository");
        }
        if (!Objects.equals(oidc.expectedRef(), BRANCH_REF_PREFIX + target.ref())) {
            throw invalidTarget(
                    "GitHub Actions ref does not match the trusted OIDC ref");
        }
        final String jobWorkflowRef = target.repo() + WORKFLOWS_PATH
                + target.workflow() + "@" + BRANCH_REF_PREFIX + target.ref();
        if (!Objects.equals(oidc.expectedJobWorkflowRef(), jobWorkflowRef)) {
            throw invalidTarget(
                    "GitHub Actions workflow does not match the trusted OIDC job workflow");
        }
        if (target.oidcRepositoryId() != null
                && !Objects.equals(oidc.expectedRepositoryId(),
                        target.oidcRepositoryId())) {
            throw invalidTarget(
                    "oidc_repository_id does not match the trusted OIDC repository id");
        }
        if (target.oidcRepositoryOwnerId() != null
                && !Objects.equals(oidc.expectedRepositoryOwnerId(),
                        target.oidcRepositoryOwnerId())) {
            throw invalidTarget("oidc_repository_owner_id does not match"
                    + " the trusted OIDC repository owner id");
        }
    }

    private static ApiException invalidTarget(final String message) {
        return apiError(
                HttpStatus.UNPROCESSABLE_ENTITY,
                ErrorCode.SANDBOX_PIPELINE_TARGET_INVALID,
                message,
                null);
    }

    private static ApiException apiError(
            final HttpStatus status,
            final ErrorCode code,
            final String message,
            final Throwable cause) {
        final ApiException ex = new ApiException(status, code, message);
        if (cause != null) {
            ex.initCause(cause);
        }
        return ex;
    }

    private static String currentActor() {
        final Authentication auth =
                SecurityContextHolder.getContext().getAuthentication();
        return auth != null && auth.getName() != null
                ? auth.getName()
                : "anonymous";
    }
}
