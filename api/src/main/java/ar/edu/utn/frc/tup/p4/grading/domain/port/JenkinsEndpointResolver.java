package ar.edu.utn.frc.tup.p4.grading.domain.port;

import ar.edu.utn.frc.tup.p4.grading.domain.GradingJob;
import ar.edu.utn.frc.tup.p4.grading.domain.JenkinsEndpoint;
import ar.edu.utn.frc.tup.p4.grading.domain.target.PipelineTarget;

/**
 * Output port that tells which Jenkins a job is dispatched to and with which
 * credentials. Implementations never log the secret.
 */
public interface JenkinsEndpointResolver {

    /**
     * @param job job about to be dispatched
     * @return the Jenkins to dispatch it to
     * @throws PermanentDispatchException when no single Jenkins can be chosen
     */
    JenkinsEndpoint resolve(GradingJob job);

    /**
     * Credentials for the Jenkins that already received a job (cancel, follow).
     *
     * @param baseUrl stored controller URL
     * @param jobName stored job name
     * @return the stored location with its credentials
     * @throws PermanentDispatchException when no credentials are known
     */
    JenkinsEndpoint resolveStored(String baseUrl, String jobName);

    /**
     * Uses the target supplied to the dispatch port when the job has not been
     * dispatched yet (HU-10.2-T2); defaults to the stored resolution path.
     *
     * @param target supplied destination for the new dispatch
     * @return the Jenkins endpoint for that target
     */
    default JenkinsEndpoint resolveTarget(PipelineTarget target) {
        return resolveStored(target.baseUrl(), target.workflow());
    }
}
