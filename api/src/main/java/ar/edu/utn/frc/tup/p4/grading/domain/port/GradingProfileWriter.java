package ar.edu.utn.frc.tup.p4.grading.domain.port;

import ar.edu.utn.frc.tup.p4.grading.domain.profile.GradingProfile;

/**
 * Port to save and update grading profiles in the catalog.
 */
public interface GradingProfileWriter {

    /**
     * Saves a grading profile, creating it or updating an existing one.
     *
     * @param profile the profile to persist
     * @return the saved profile
     */
    GradingProfile save(GradingProfile profile);

    /**
     * Inserts a new profile; fails if the id already exists.
     *
     * @param profile the profile to create
     * @return the created profile
     */
    GradingProfile insert(GradingProfile profile);
}
