package ar.edu.utn.frc.tup.p4.grading.adapter.credentials;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/**
 * Enables {@link PipelineTargetProperties} for credential resolution.
 */
@Configuration
@EnableConfigurationProperties(PipelineTargetProperties.class)
public class PipelineTargetCredentialsConfiguration {
}
