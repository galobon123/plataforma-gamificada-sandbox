package ar.edu.utn.frc.tup.p4.grading.adapter.controller.profile;

import ar.edu.utn.frc.tup.p4.grading.domain.profile.GradingProfile;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.math.BigDecimal;
import java.util.List;

/**
 * Wire response for an administrative grading profile view (HU-8.2-T1).
 *
 * @param id profile identifier
 * @param displayName friendly display name
 * @param active whether profile is available
 * @param image runner image
 * @param desktopToolchainImage optional desktop toolchain image
 * @param cpus CPU allocation
 * @param pids process limit
 * @param cardTypes supported card types
 * @param limits resource limits
 * @param toolVersion tool version shipped by the image, null when not declared
 */
public record GradingProfileAdminResponse(
        String id,
        @JsonProperty("display_name") String displayName,
        boolean active,
        String image,
        @JsonProperty("desktop_toolchain_image") String desktopToolchainImage,
        BigDecimal cpus,
        int pids,
        @JsonProperty("card_types") List<GradingProfileResponse.CardTypeResponse> cardTypes,
        GradingProfileResponse.LimitsResponse limits,
        @JsonProperty("tool_version") String toolVersion) {

    /**
     * Maps a domain profile to wire response.
     *
     * @param profile domain profile
     * @return wire response
     */
    public static GradingProfileAdminResponse from(final GradingProfile profile) {
        return new GradingProfileAdminResponse(
                profile.id(),
                profile.displayName(),
                profile.active(),
                profile.image(),
                profile.desktopToolchainImage(),
                profile.cpus(),
                profile.pids(),
                profile.cardTypes().stream().map(GradingProfileResponse.CardTypeResponse::from).toList(),
                GradingProfileResponse.LimitsResponse.from(profile),
                profile.toolVersion()
        );
    }
}
