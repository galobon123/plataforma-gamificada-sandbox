package ar.edu.utn.frc.tup.p4.grading.domain.port;

import java.util.UUID;

/**
 * Port that checks whether real (non-dry-run) submissions exist for a
 * {@code (tests_repo, tests_path)} scope (HU-10.3-T2).
 */
public interface RealSubmissions {


    /** Checks submissions only inside an organization.
     * @param testsRepo tests repository
     * @param testsPath path to grading configuration
     * @param organizationId owning organization
     * @return whether a real submission exists in that organization
     */
    boolean existsFor(String testsRepo, String testsPath, UUID organizationId);
}
