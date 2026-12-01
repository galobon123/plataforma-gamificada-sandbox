package ar.edu.utn.frc.tup.p4.architecture;

import ar.edu.utn.frc.tup.p4.authz.ServiceEndpointArchitecture;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;

/** Checks every registered service-reachable route against explicit starter service scopes. */
@SpringBootTest(properties = "spring.kafka.listener.auto-startup=false")
class ServiceEndpointArchitectureTest {

    @Autowired
    private ApplicationContext context;

    @Test
    void serviceReachableRoutesDeclareAServiceScope() {
        assertDoesNotThrow(() -> ServiceEndpointArchitecture.assertServiceScopesDeclared(context, Map.of()));
    }
}
