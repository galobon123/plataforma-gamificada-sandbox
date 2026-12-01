package ar.edu.utn.frc.tup.p4.grading.adapter;

import ar.edu.utn.frc.tup.p4.grading.usecase.RetentionPolicy;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Wires the retention policy of the terminal job sweep, only when the
 * retention switch is on (HU-1.2-T6).
 */
@Configuration
@ConditionalOnProperty(name = "app.retention.enabled", havingValue = "true")
@EnableConfigurationProperties(RetentionProperties.class)
public class RetentionConfiguration {

    /**
     * @param properties the retention settings holding the window
     * @return the policy that computes the deadline of each terminal job
     */
    @Bean
    public RetentionPolicy retentionPolicy(final RetentionProperties properties) {
        return new RetentionPolicy(properties.duration());
    }
}
