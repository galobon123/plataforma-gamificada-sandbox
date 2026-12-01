package ar.edu.utn.frc.tup.p4.grading.adapter;

import ar.edu.utn.frc.tup.p4.grading.domain.port.ChallengeStatisticsProvider;
import ar.edu.utn.frc.tup.p4.grading.usecase.GetChallengeStatistics;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Spring configuration providing challenge statistics domain beans.
 */
@Configuration
public class ChallengeStatisticsConfiguration {

    /**
     * Creates the get challenge statistics use case.
     *
     * @param provider challenge statistics provider port
     * @return challenge grading statistics use case
     */
    @Bean
    public GetChallengeStatistics getChallengeStatistics(final ChallengeStatisticsProvider provider) {
        return new GetChallengeStatistics(provider);
    }
}
