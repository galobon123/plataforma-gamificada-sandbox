package ar.edu.utn.frc.tup.p4.grading.adapter.jenkins;

import ar.edu.utn.frc.tup.p4.grading.domain.JenkinsTargetRules;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Registration rules of JENKINS pipeline targets for the admin API. */
@Configuration
@EnableConfigurationProperties(JenkinsTargetProperties.class)
public class JenkinsTargetConfiguration {

    /**
     * @param properties registration policy
     * @return the rules applied by the admin API
     */
    @Bean
    JenkinsTargetRules jenkinsTargetRules(final JenkinsTargetProperties properties) {
        return properties.rules();
    }
}
