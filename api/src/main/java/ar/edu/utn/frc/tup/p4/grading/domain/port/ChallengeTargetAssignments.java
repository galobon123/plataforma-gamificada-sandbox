package ar.edu.utn.frc.tup.p4.grading.domain.port;

import ar.edu.utn.frc.tup.p4.grading.domain.ChallengeTargetAssignment;
import java.util.Optional;
import java.util.UUID;

/**
 * Port for reading and mutating challenge target assignments per
 * {@code (tests_repo, tests_path)} (HU-10.3-T2). Every operation takes the owning organization, so a caller
 * cannot read or write an assignment without an explicit organization.
 */
public interface ChallengeTargetAssignments {

    /** Reads an assignment inside an organization.
     * @param testsRepo tests repository
     * @param testsPath path to grading configuration
     * @param organizationId owning organization
     * @return assignment when present
     */
    Optional<ChallengeTargetAssignment> find(String testsRepo, String testsPath, UUID organizationId);

    /** Writes an assignment inside an organization.
     * @param testsRepo tests repository
     * @param testsPath path to grading configuration
     * @param pipelineTargetId target to assign
     * @param assignedBy identity performing the assignment
     * @param organizationId owning organization
     * @return persisted assignment
     */
    ChallengeTargetAssignment upsert(String testsRepo, String testsPath, long pipelineTargetId,
            String assignedBy, UUID organizationId);

    /** Deletes an assignment inside an organization.
     * @param testsRepo tests repository
     * @param testsPath path to grading configuration
     * @param organizationId owning organization
     */
    void delete(String testsRepo, String testsPath, UUID organizationId);
}
