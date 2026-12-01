package ar.edu.utn.frc.tup.p4.grading.adapter.jenkins;

import ar.edu.utn.frc.tup.p4.grading.domain.port.CredentialResolver;
import ar.edu.utn.frc.tup.p4.grading.domain.port.JenkinsEndpointResolver;
import ar.edu.utn.frc.tup.p4.grading.domain.port.PipelineTargets;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Chooses how the Jenkins of a job is resolved while Jenkins is enabled. */
@Configuration
@ConditionalOnProperty(name = "app.jenkins.enabled", havingValue = "true")
public class JenkinsEndpointConfiguration {

    /**
     * @param properties {@code app.jenkins.*} settings, the bootstrap
     * @param targets registered destinations
     * @param credentials resolves credential references
     * @return the resolver: registered destination first, then the properties
     */
    @Bean
    JenkinsEndpointResolver jenkinsEndpointResolver(final JenkinsProperties properties, final PipelineTargets targets,
                                                    final CredentialResolver credentials) {
        return new PipelineTargetJenkinsEndpointResolver(targets, credentials,
                new PropertiesJenkinsEndpointResolver(properties));
    }
}
