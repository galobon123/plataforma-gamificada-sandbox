package ar.edu.utn.frc.tup.p4.grading.adapter.controller.profile;

import ar.edu.utn.frc.tup.p4.grading.domain.profile.GradingProfile;
import java.util.List;

/**
 * Wire response for grading profiles list (HU-8.1-T4).
 *
 * @param profiles list of profiles
 */
public record GradingProfilesResponse(List<GradingProfileResponse> profiles) {

    /**
     * Maps domain profiles to wire response.
     *
     * @param profiles domain profiles
     * @return wire response
     */
    public static GradingProfilesResponse from(final List<GradingProfile> profiles) {
        return new GradingProfilesResponse(profiles.stream().map(GradingProfileResponse::from).toList());
    }
}
