package ar.edu.utn.frc.tup.p4.grading.adapter.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.ColumnDefault;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import org.springframework.data.domain.Persistable;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/**
 * JPA entity mapping table grading_profile.
 */
@Entity
@Table(name = "grading_profile")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor
public class GradingProfileEntity implements Persistable<String> {

    /** Maximum length of profile id. */
    private static final int ID_LENGTH = 50;

    /** Maximum length of display name. */
    private static final int DISPLAY_NAME_LENGTH = 100;

    /** Maximum length of runner image references. */
    private static final int IMAGE_LENGTH = 300;

    /** Maximum length of the tool version (V44). */
    private static final int TOOL_VERSION_LENGTH = 50;

    /** Precision of cpus column. */
    private static final int CPUS_PRECISION = 6;

    /** Scale of cpus column. */
    private static final int CPUS_SCALE = 2;

    /** Canonical identifier of the profile. */
    @Id
    @Column(name = "id", nullable = false, length = ID_LENGTH)
    private String id;

    /** Friendly name for teacher interfaces. */
    @Column(name = "display_name", nullable = false, length = DISPLAY_NAME_LENGTH)
    private String displayName;

    /** Whether the profile is active for new runs. */
    @Column(name = "active", nullable = false)
    private boolean active;

    /** Pinned runner image reference with sha256 digest. */
    @Column(name = "image", nullable = false, length = IMAGE_LENGTH)
    private String image;

    /** Pinned desktop toolchain image reference with sha256 digest (optional). */
    @Column(name = "desktop_toolchain_image", length = IMAGE_LENGTH)
    private String desktopToolchainImage;

    /** Explanatory note when grading and desktop images differ (optional). */
    @Column(name = "desktop_alignment_note", columnDefinition = "TEXT")
    private String desktopAlignmentNote;

    /** CPU quota allocated to the runner. */
    @Column(name = "cpus", nullable = false, precision = CPUS_PRECISION, scale = CPUS_SCALE)
    private BigDecimal cpus;

    /** Max process limit for runner. */
    @Column(name = "pids", nullable = false)
    private Integer pids;

    /** Minimum timeout in seconds a grading.yml may ask for. */
    @ColumnDefault("1")
    @Column(name = "min_timeout_sec", nullable = false)
    private Integer minTimeoutSec;

    /** Minimum memory in megabytes a grading.yml may ask for. */
    @ColumnDefault("256")
    @Column(name = "min_memory_mb", nullable = false)
    private Integer minMemoryMb;

    /** Default timeout in seconds. */
    @Column(name = "default_timeout_sec", nullable = false)
    private Integer defaultTimeoutSec;

    /** Default memory in megabytes. */
    @Column(name = "default_memory_mb", nullable = false)
    private Integer defaultMemoryMb;

    /** Maximum allowed timeout in seconds. */
    @Column(name = "max_timeout_sec", nullable = false)
    private Integer maxTimeoutSec;

    /** Maximum allowed memory in megabytes. */
    @Column(name = "max_memory_mb", nullable = false)
    private Integer maxMemoryMb;

    /** Timeout options offered in frontend as JSON array. */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "timeout_options_sec", nullable = false)
    private List<Integer> timeoutOptionsSec;

    /** Memory options offered in frontend as JSON array. */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "memory_options_mb", nullable = false)
    private List<Integer> memoryOptionsMb;

    /** Card types and selector specifications as JSON array. */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "card_types", nullable = false)
    private List<CardTypeJson> cardTypes;

    /** Tool version shipped by the image; null when the catalog does not declare it (V44). */
    @Column(name = "tool_version", length = TOOL_VERSION_LENGTH)
    private String toolVersion;

    /**
     * Creation timestamp filled by database.
     */
    @Column(name = "created_at", nullable = false, insertable = false, updatable = false,
            columnDefinition = "TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP")
    private Instant createdAt;

    /**
     * Last update timestamp written by adapter with Clock.
     */
    @Column(name = "updated_at", nullable = false,
            columnDefinition = "TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP")
    private Instant updatedAt;

    /**
     * New while the database has not filled {@code created_at}, so
     * {@code persist} fails on a duplicate id (issue 349).
     *
     * @return true when the row does not exist yet
     */
    @Override
    @Transient
    public boolean isNew() {
        return createdAt == null;
    }

    /** Card selector JSON shape.
     * @param field field name
     * @param label display label
     * @param format validation rule format
     * @param min minimum elements
     * @param max maximum elements */
    public record CardSelectorJson(String field, String label, String format, int min, int max) { }

    /** Card type JSON shape.
     * @param id card type identifier
     * @param label display label
     * @param selectors selector list */
    public record CardTypeJson(String id, String label, List<CardSelectorJson> selectors) { }
}
