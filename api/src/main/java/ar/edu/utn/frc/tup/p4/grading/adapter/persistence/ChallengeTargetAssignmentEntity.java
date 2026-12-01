package ar.edu.utn.frc.tup.p4.grading.adapter.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import java.io.Serial;
import java.io.Serializable;
import java.time.OffsetDateTime;
import java.util.Objects;
import java.util.UUID;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * JPA entity for {@code challenge_target_assignment} (HU-10.3-T1).
 */
@Entity
@Table(name = "challenge_target_assignment")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ChallengeTargetAssignmentEntity {

    /** Maximum length for {@code tests_repo}. */
    public static final int MAX_TESTS_REPO_LENGTH = 200;

    /** Maximum length for {@code tests_path} in the persistence schema. */
    public static final int MAX_TESTS_PATH_LENGTH = 500;

    /** Maximum length for {@code assigned_by}. */
    public static final int MAX_ASSIGNED_BY_LENGTH = 100;

    /** Composite primary key {@code (organization_id, tests_repo, tests_path)}. */
    @EmbeddedId
    private ChallengeTargetAssignmentId id;

    /** Foreign key to {@code pipeline_target(id)}. */
    @Column(name = "pipeline_target_id", nullable = false)
    private Long pipelineTargetId;

    /** Identifier of the user who assigned the target, if recorded. */
    @Column(name = "assigned_by", length = MAX_ASSIGNED_BY_LENGTH)
    private String assignedBy;

    /** Timestamp when the assignment was recorded or updated. */
    @Column(name = "assigned_at", nullable = false)
    private OffsetDateTime assignedAt;

    /**
     * Populates {@code assignedAt} before insert when not explicitly set.
     */
    @PrePersist
    void onCreate() {
        if (assignedAt == null) {
            assignedAt = OffsetDateTime.now();
        }
    }

    /**
     * Composite primary key {@code (tests_repo, tests_path)} for
     * {@link ChallengeTargetAssignmentEntity}.
     */
    @Embeddable
    @Getter
    @Setter
    @NoArgsConstructor
    @EqualsAndHashCode
    public static class ChallengeTargetAssignmentId implements Serializable {

        @Serial
        private static final long serialVersionUID = 1L;

        /** Owning organization. */
        @Column(name = "organization_id", nullable = false)
        private UUID organizationId;

        /** Tests repository in {@code owner/repo} format. */
        @Column(name = "tests_repo", nullable = false, length = MAX_TESTS_REPO_LENGTH)
        private String testsRepo;

        /** Relative path to {@code grading.yml} inside the tests repository. */
        @Column(name = "tests_path", nullable = false, length = MAX_TESTS_PATH_LENGTH)
        private String testsPath;

        /**
         * Creates a key for an explicit organization.
         *
         * @param organization owning organization, never null
         * @param repo tests repository in {@code owner/repo} format
         * @param path relative path to {@code grading.yml}
         */
        public ChallengeTargetAssignmentId(final UUID organization, final String repo,
                                           final String path) {
            this.organizationId = Objects.requireNonNull(organization, "organizationId");
            this.testsRepo = repo;
            this.testsPath = path;
        }

        /**
         * Replaces the owning organization.
         *
         * @param organization owning organization, never null
         */
        public void setOrganizationId(final UUID organization) {
            this.organizationId = Objects.requireNonNull(organization, "organizationId");
        }
    }
}
