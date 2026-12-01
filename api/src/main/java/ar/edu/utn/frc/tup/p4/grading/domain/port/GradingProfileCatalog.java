package ar.edu.utn.frc.tup.p4.grading.domain.port;

import ar.edu.utn.frc.tup.p4.grading.domain.profile.GradingProfile;

import java.util.List;
import java.util.Optional;

/**
 * Port to query the grading profile catalog.
 */
public interface GradingProfileCatalog {

    /**
     * Finds a profile by id regardless of active state.
     *
     * @param id profile identifier
     * @return optional containing the profile if found
     */
    Optional<GradingProfile> find(String id);

    /**
     * Lists all profiles ordered by id.
     *
     * @return list of all profiles
     */
    List<GradingProfile> findAll();

    /**
     * Lists all active profiles ordered by id.
     *
     * @return list of active profiles
     */
    List<GradingProfile> findActive();
}
