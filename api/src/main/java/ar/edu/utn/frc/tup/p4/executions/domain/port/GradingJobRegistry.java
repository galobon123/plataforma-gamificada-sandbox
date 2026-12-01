package ar.edu.utn.frc.tup.p4.executions.domain.port;

import ar.edu.utn.frc.tup.p4.executions.domain.AcceptedJobExtras;
import ar.edu.utn.frc.tup.p4.executions.domain.GradingInputs;
import ar.edu.utn.frc.tup.p4.executions.domain.PublicationIdentity;

import java.util.Optional;
import java.util.UUID;

/**
 * Alta del job de corrección de una ejecución {@code source} (HU-1.1-T3, T4).
 * Participa de la transacción de quien llama.
 */
public interface GradingJobRegistry {


    /** Serializes a source pair inside one organization.
     * @param attemptId student attempt identifier
     * @param sourceSha student commit identifier
     * @param organizationId owning organization
     */
    void acquireSourcePairLock(String attemptId, String sourceSha, UUID organizationId);


    /** Finds a source pair only inside the requested organization.
     * @param attemptId student attempt identifier
     * @param sourceSha student commit identifier
     * @param organizationId owning organization
     * @return execution identifier when the pair already exists
     */
    Optional<UUID> findExecutionIdByAttemptIdAndSourceSha(String attemptId, String sourceSha, UUID organizationId);



    /** Inserts a job with the organization's scope.
     * @param executionId public execution identifier
     * @param attemptId student attempt identifier
     * @param profileId execution profile
     * @param inputs source and test inputs
     * @param organizationId owning organization
     */
    void insertPendingJob(UUID executionId, String attemptId, String profileId, GradingInputs inputs,
            UUID organizationId);

    /** Finds the job of an {@code evaluation_ref} on a submission only inside the requested organization.
     * @param attemptId student attempt identifier
     * @param sourceSha student commit identifier
     * @param evaluationRef reference of the run
     * @param organizationId owning organization
     * @return execution identifier when the job already exists
     */
    Optional<UUID> findExecutionIdByAttemptIdAndSourceSha(String attemptId, String sourceSha, String evaluationRef,
            UUID organizationId);

    /** Inserts a job for an {@code evaluation_ref} with the organization's scope.
     * @param executionId public execution identifier
     * @param attemptId student attempt identifier
     * @param profileId execution profile
     * @param inputs source and test inputs
     * @param evaluationRef reference of the run on the submission
     * @param organizationId owning organization
     */
    void insertPendingJob(UUID executionId, String attemptId, String profileId, GradingInputs inputs,
            String evaluationRef, UUID organizationId);

    /** Inserts a job that records the Practical publication it grades, with the organization's scope.
     * @param executionId public execution identifier
     * @param attemptId student attempt identifier
     * @param profileId execution profile
     * @param inputs source and test inputs
     * @param evaluationRef reference of the run on the submission, {@code null} when none
     * @param publication {@code publication_id} and {@code publication_revision} of Practical
     * @param organizationId owning organization
     */
    void insertPendingJob(UUID executionId, String attemptId, String profileId, GradingInputs inputs,
            String evaluationRef, PublicationIdentity publication, UUID organizationId);

    /** Inserts a job that also stores the component stacks of the frozen composition it grades.
     * @param executionId public execution identifier
     * @param attemptId student attempt identifier
     * @param profileId execution profile
     * @param inputs source and test inputs
     * @param extras evaluation reference, publication and component stacks of the request
     * @param organizationId owning organization
     */
    void insertPendingJob(UUID executionId, String attemptId, String profileId, GradingInputs inputs,
            AcceptedJobExtras extras, UUID organizationId);
}
