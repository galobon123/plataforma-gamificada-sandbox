package ar.edu.utn.frc.tup.p4.grading.adapter.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import java.time.Instant;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.Generated;
import org.hibernate.generator.EventType;

/**
 * JPA entity mapping the {@code pipeline_target} table (V25, HU-10.1-T1).
 */
@Entity
@Table(name = "pipeline_target")
@Getter
@Setter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor
public class PipelineTargetEntity {

    /** Default Git branch or ref when none is specified. */
    private static final String DEFAULT_REF = "main";

    /** Maximum length of kind and OIDC numeric identifier columns. */
    private static final int SMALL_LENGTH = 20;

    /** Maximum length of name, ref, credential_ref and updated_by columns. */
    private static final int MEDIUM_LENGTH = 100;

    /** Maximum length of repo and workflow columns. */
    private static final int REPO_LENGTH = 200;

    /** Maximum length of base_url column. */
    private static final int URL_LENGTH = 300;

    /** Surrogate primary key ({@code BIGSERIAL}). */
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "id")
    private Long id;

    /** Unique display name of the execution target. */
    @Column(name = "name", nullable = false, length = MEDIUM_LENGTH)
    private String name;

    /** Execution backend kind ({@code GITHUB_ACTIONS} or {@code JENKINS}). */
    @Column(name = "kind", nullable = false, length = SMALL_LENGTH)
    private String kind;

    /** Repository as {@code owner/name} (or Jenkins repository identifier). */
    @Column(name = "repo", nullable = false, length = REPO_LENGTH)
    private String repo;

    /** Workflow file name or Jenkins job path. */
    @Column(name = "workflow", nullable = false, length = REPO_LENGTH)
    private String workflow;

    /** Git branch or ref to dispatch (default {@code main}). */
    @Column(name = "ref", nullable = false, length = MEDIUM_LENGTH)
    private String ref = DEFAULT_REF;

    /** Base URL required for Jenkins targets; null for GitHub Actions. */
    @Column(name = "base_url", length = URL_LENGTH)
    private String baseUrl;

    /** Reference to the dispatch credential (e.g. {@code env:VAR_NAME}). */
    @Column(name = "credential_ref", nullable = false, length = MEDIUM_LENGTH)
    private String credentialRef;

    /** Expected numeric GitHub OIDC {@code repository_id} claim (optional). */
    @Column(name = "oidc_repository_id", length = SMALL_LENGTH)
    private String oidcRepositoryId;

    /** Expected numeric GitHub OIDC {@code repository_owner_id} claim. */
    @Column(name = "oidc_repository_owner_id", length = SMALL_LENGTH)
    private String oidcRepositoryOwnerId;

    /**
     * Whether the target can be selected for new runs
     * (defaults to {@code true}).
     */
    @Column(name = "active", nullable = false)
    private boolean active = true;

    /** Whether this row is the platform default target. */
    @Column(name = "is_default", nullable = false)
    private boolean defaultTarget;

    /** Creation timestamp filled by the database, re-read after insert. */
    @Setter(AccessLevel.NONE)
    @Generated(event = EventType.INSERT)
    @Column(name = "created_at", nullable = false, insertable = false, updatable = false,
            columnDefinition = "TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP")
    private Instant createdAt;

    /** Last modification timestamp, stamped by the adapter clock. */
    @Column(name = "updated_at", nullable = false,
            columnDefinition = "TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP")
    private Instant updatedAt;

    /** User identifier who performed the last update (optional). */
    @Column(name = "updated_by", length = MEDIUM_LENGTH)
    private String updatedBy;

    /** Applies SQL column defaults when fields are left null before insert. */
    @PrePersist
    void applyColumnDefaults() {
        if (ref == null) {
            ref = DEFAULT_REF;
        }
    }
}
