package ar.edu.utn.frc.tup.p4.grading.adapter.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;

/**
 * JPA entity mapping table {@code grading_profile_audit} (#403).
 */
@Entity
@Table(name = "grading_profile_audit")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor
public class GradingProfileAuditEntity {

    /** Maximum length of profile id. */
    private static final int PROFILE_ID_LENGTH = 50;

    /** Maximum length of action name. */
    private static final int ACTION_LENGTH = 50;

    /** Maximum length of author identifier. */
    private static final int AUTHOR_LENGTH = 100;

    /** Surrogate primary key ({@code BIGSERIAL}). */
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "id")
    private Long id;

    /** Profile canonical identifier. */
    @Column(name = "profile_id", nullable = false, length = PROFILE_ID_LENGTH)
    private String profileId;

    /** Administrative action performed (e.g. CREATE, UPDATE, ACTIVATE, DEACTIVATE). */
    @Column(name = "action", nullable = false, length = ACTION_LENGTH)
    private String action;

    /** Authenticated user or principal who triggered the mutation. */
    @Column(name = "author", nullable = false, length = AUTHOR_LENGTH)
    private String author;

    /** Bounded JSON snapshot of profile before mutation, or null on creation. */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "before_state")
    private String beforeState;

    /** Bounded JSON snapshot of profile after mutation, or null on deletion. */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "after_state")
    private String afterState;

    /** Timestamp of mutation event. */
    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    /**
     * Creates an entity instance without an id for persistence.
     *
     * @param newProfileId profile identifier
     * @param newAction mutation action
     * @param newAuthor author identifier
     * @param newBeforeState snapshot before mutation
     * @param newAfterState snapshot after mutation
     * @param newCreatedAt timestamp of event
     */
    public GradingProfileAuditEntity(final String newProfileId,
                                    final String newAction,
                                    final String newAuthor,
                                    final String newBeforeState,
                                    final String newAfterState,
                                    final Instant newCreatedAt) {
        this.profileId = newProfileId;
        this.action = newAction;
        this.author = newAuthor;
        this.beforeState = newBeforeState;
        this.afterState = newAfterState;
        this.createdAt = newCreatedAt;
    }
}
