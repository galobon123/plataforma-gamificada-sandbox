package ar.edu.utn.frc.tup.p4.shared.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * Fails the startup when Eureka is enabled without a service URL.
 */
@Component
@ConditionalOnProperty(name = "eureka.client.enabled", havingValue = "true", matchIfMissing = true)
public class EurekaUrlValidator {

    /**
     * @param defaultZone value of eureka.client.service-url.defaultZone
     */
    public EurekaUrlValidator(
            @Value("${eureka.client.service-url.defaultZone:}") final String defaultZone) {
        if (defaultZone == null || defaultZone.isBlank() || defaultZone.contains("${")) {
            throw new IllegalStateException(
                    "eureka.client.service-url.defaultZone must not be blank when Eureka is enabled: set EUREKA_URL");
        }
    }
}
