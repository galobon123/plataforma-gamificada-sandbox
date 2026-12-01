package ar.edu.utn.frc.tup.p4.grading.adapter;

import ar.edu.utn.frc.tup.p4.executions.domain.DryRunLimitPolicy;
import ar.edu.utn.frc.tup.p4.executions.domain.port.ChallengeDryRunStorage;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;

/**
 * Wires the per-challenge dry-run limit independently from YAML parsing.
 */
@Configuration
@EnableConfigurationProperties(DryRunLimitProperties.class)
public class DryRunLimitConfiguration {

    /**
     * @param storage persistence adapter for challenge coordination and counts
     * @param properties configured dry-run limits
     * @param clock time source
     * @return per-challenge dry-run limit policy
     */
    @Bean
    public DryRunLimitPolicy dryRunLimitPolicy(final ChallengeDryRunStorage storage,
                                               final DryRunLimitProperties properties,
                                               final Clock clock) {
        return new DryRunLimitPolicy(storage, properties.toDomainConfig(), clock);
    }
}
