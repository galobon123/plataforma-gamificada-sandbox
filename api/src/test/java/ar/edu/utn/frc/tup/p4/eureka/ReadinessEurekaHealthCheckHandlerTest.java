package ar.edu.utn.frc.tup.p4.eureka;

import ar.edu.utn.frc.tup.p4.shared.config.ReadinessEurekaHealthCheckHandler;
import com.netflix.appinfo.InstanceInfo.InstanceStatus;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.health.actuate.endpoint.HealthEndpoint;
import org.springframework.boot.health.actuate.endpoint.IndicatedHealthDescriptor;
import org.springframework.boot.health.contributor.Status;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Pruebas unitarias del adaptador entre readiness de Actuator y Eureka.
 */
class ReadinessEurekaHealthCheckHandlerTest {

    private HealthEndpoint healthEndpoint;

    private IndicatedHealthDescriptor readiness;

    private ReadinessEurekaHealthCheckHandler handler;

    @BeforeEach
    void setUp() {
        healthEndpoint = mock(HealthEndpoint.class);
        readiness = mock(IndicatedHealthDescriptor.class);
        when(healthEndpoint.healthForPath("readiness")).thenReturn(readiness);
        handler = new ReadinessEurekaHealthCheckHandler(healthEndpoint);
    }

    @Test
    void mapsReadinessUpToEurekaUp() {
        when(readiness.getStatus()).thenReturn(Status.UP);

        InstanceStatus status = handler.getStatus(InstanceStatus.UNKNOWN);

        assertThat(status).isEqualTo(InstanceStatus.UP);
        verify(healthEndpoint).healthForPath("readiness");
    }

    @Test
    void mapsReadinessDownToEurekaDown() {
        when(readiness.getStatus()).thenReturn(Status.DOWN);

        InstanceStatus status = handler.getStatus(InstanceStatus.UNKNOWN);

        assertThat(status).isEqualTo(InstanceStatus.DOWN);
    }

    @Test
    void mapsReadinessOutOfServiceToEurekaDown() {
        when(readiness.getStatus()).thenReturn(Status.OUT_OF_SERVICE);

        InstanceStatus status = handler.getStatus(InstanceStatus.UNKNOWN);

        assertThat(status).isEqualTo(InstanceStatus.DOWN);
    }

    @Test
    void mapsReadinessUnknownToEurekaUnknown() {
        when(readiness.getStatus()).thenReturn(Status.UNKNOWN);

        InstanceStatus status = handler.getStatus(InstanceStatus.UP);

        assertThat(status).isEqualTo(InstanceStatus.UNKNOWN);
    }

    @Test
    void reportsUnknownWhenReadinessGroupIsMissing() {
        when(healthEndpoint.healthForPath("readiness")).thenReturn(null);

        InstanceStatus status = handler.getStatus(InstanceStatus.UP);

        assertThat(status).isEqualTo(InstanceStatus.UNKNOWN);
    }
}
