package ar.edu.utn.frc.tup.p4.grading.adapter.controller.profile;

import ar.edu.utn.frc.tup.p4.grading.domain.profile.CardType;
import ar.edu.utn.frc.tup.p4.grading.domain.profile.GradingProfile;
import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.util.List;
import java.util.Objects;

/**
 * Wire request body for updating a grading profile (HU-8.2-T1).
 *
 * @param displayName friendly display name
 * @param image runner image pinned by sha256
 * @param desktopToolchainImage optional desktop toolchain image pinned by sha256
 * @param cpus CPU allocation
 * @param pids process limit
 * @param defaultTimeoutSec default timeout in seconds
 * @param defaultMemoryMb default memory in MB
 * @param maxTimeoutSec maximum timeout in seconds
 * @param maxMemoryMb maximum memory in MB
 * @param timeoutOptionsSec available timeout choices in seconds
 * @param memoryOptionsMb available memory choices in MB
 * @param cardTypes supported card types
 * @param toolVersion optional tool version; omitted keeps it unless the image changes unless the image changes
 * @param minTimeoutSec optional minimum timeout in seconds; omitted keeps the stored minimum
 * @param minMemoryMb optional minimum memory in MB; omitted keeps the stored minimum
 */
@SuppressWarnings("PMD.UnusedPrivateField") // constants are used by the record header annotations (PMD false positive)
public record UpdateGradingProfileRequest(
        @JsonProperty("display_name") @NotBlank @Size(max = DISPLAY_NAME_MAX_LENGTH)
        String displayName,
        @NotBlank @Size(max = IMAGE_MAX_LENGTH)
        String image,
        @JsonProperty("desktop_toolchain_image") @Size(max = IMAGE_MAX_LENGTH)
        String desktopToolchainImage,
        @NotNull
        BigDecimal cpus,
        @NotNull
        Integer pids,
        @JsonProperty("default_timeout_sec") @NotNull
        Integer defaultTimeoutSec,
        @JsonProperty("default_memory_mb") @NotNull
        Integer defaultMemoryMb,
        @JsonProperty("max_timeout_sec") @NotNull
        Integer maxTimeoutSec,
        @JsonProperty("max_memory_mb") @NotNull
        Integer maxMemoryMb,
        @JsonProperty("timeout_options_sec") @NotNull
        List<Integer> timeoutOptionsSec,
        @JsonProperty("memory_options_mb") @NotNull
        List<Integer> memoryOptionsMb,
        @JsonProperty("card_types") @NotNull @Valid
        List<CardTypeRequest> cardTypes,
        @JsonProperty("tool_version") @Size(max = GradingProfile.MAX_TOOL_VERSION_LENGTH)
        @Pattern(regexp = ".*\\S.*")
        String toolVersion,
        @JsonProperty("min_timeout_sec")
        Integer minTimeoutSec,
        @JsonProperty("min_memory_mb")
        Integer minMemoryMb) {

    /** Maximum allowed characters for display name. */
    private static final int DISPLAY_NAME_MAX_LENGTH = 100;

    /** Maximum allowed characters for image names. */
    private static final int IMAGE_MAX_LENGTH = 300;

    /**
     * Converts to domain {@link GradingProfile}.
     *
     * <p>Mandatory fields are passed verbatim; a null fails loudly instead of
     * being coalesced into a silent default. Over HTTP Bean Validation already
     * rejects such a request before this method runs.</p>
     *
     * <p>The {@code active} placeholder here is {@code false} on purpose: this
     * request never carries that flag, and
     * {@link ar.edu.utn.frc.tup.p4.grading.adapter.GradingProfileAdminService#update}
     * rebuilds the persisted profile preserving the stored {@code active} value,
     * so this field is not what ends up saved.</p>
     *
     * <p>A minimum the request omits is the one of the stored profile, so a client that does not know the minimums
     * cannot lower them by saving the profile.</p>
     *
     * @param id profile identifier
     * @param stored the profile as it is stored
     * @return domain grading profile
     */
    public GradingProfile toDomain(final String id, final GradingProfile stored) {
        final List<CardType> domainCardTypes = Objects.requireNonNull(cardTypes, "cardTypes")
                .stream().map(CardTypeRequest::toDomain).toList();
        return new GradingProfile(
                id,
                displayName,
                false,
                image,
                desktopToolchainImage,
                null,
                Objects.requireNonNull(cpus, "cpus"),
                Objects.requireNonNull(pids, "pids"),
                minTimeoutSec == null ? stored.minTimeoutSec() : minTimeoutSec,
                minMemoryMb == null ? stored.minMemoryMb() : minMemoryMb,
                Objects.requireNonNull(defaultTimeoutSec, "defaultTimeoutSec"),
                Objects.requireNonNull(defaultMemoryMb, "defaultMemoryMb"),
                Objects.requireNonNull(maxTimeoutSec, "maxTimeoutSec"),
                Objects.requireNonNull(maxMemoryMb, "maxMemoryMb"),
                timeoutOptionsSec,
                memoryOptionsMb,
                domainCardTypes,
                toolVersion
        );
    }
}
