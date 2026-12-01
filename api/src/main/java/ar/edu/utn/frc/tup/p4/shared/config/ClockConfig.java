package ar.edu.utn.frc.tup.p4.shared.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;

/**
 * System clock configuration class.
 */
@Configuration
public class ClockConfig {

    /**
     * @return system UTC clock bean.
     */
    @Bean
    public Clock clock() {
        return Clock.systemUTC();
    }
}
