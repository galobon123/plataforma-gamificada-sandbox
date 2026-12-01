package ar.edu.utn.frc.tup.p4.grading.adapter.jenkins;

import ar.edu.utn.frc.tup.p4.grading.domain.GradingJob;
import ar.edu.utn.frc.tup.p4.grading.domain.JenkinsEndpoint;
import ar.edu.utn.frc.tup.p4.grading.domain.port.JenkinsEndpointResolver;

/**
 * Resolves the Jenkins configured in {@code app.jenkins.*} (the bootstrap
 * destination); a stored URL keeps its place and gets the configured credentials.
 */
public final class PropertiesJenkinsEndpointResolver implements JenkinsEndpointResolver {

    /** Settings. */
    private final JenkinsProperties properties;

    /**
     * @param props settings
     */
    public PropertiesJenkinsEndpointResolver(final JenkinsProperties props) {
        this.properties = props;
    }

    @Override
    public JenkinsEndpoint resolve(final GradingJob job) {
        return new JenkinsEndpoint(properties.baseUrl(), properties.jobName(), properties.user(),
                properties.apiToken());
    }

    @Override
    public JenkinsEndpoint resolveStored(final String baseUrl, final String jobName) {
        return new JenkinsEndpoint(baseUrl, jobName, properties.user(), properties.apiToken());
    }
}
