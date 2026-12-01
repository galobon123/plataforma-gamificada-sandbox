package ar.edu.utn.frc.tup.p4.grading.adapter.controller.profile;

import ar.edu.utn.frc.tup.p4.grading.domain.profile.GradingProfile;

import java.util.List;

/**
 * Wire response for administrative grading profiles list (HU-8.2-T1).
 *
 * @param profiles list of profiles
 */
public record GradingProfilesAdminResponse(List<GradingProfileAdminResponse> profiles) {

    /**
     * Maps domain profiles to wire response.
     *
     * @param profiles domain profiles
     * @return wire response
     */
    public static GradingProfilesAdminResponse from(final List<GradingProfile> profiles) {
        return new GradingProfilesAdminResponse(
                profiles.stream().map(GradingProfileAdminResponse::from).toList());
    }
}
