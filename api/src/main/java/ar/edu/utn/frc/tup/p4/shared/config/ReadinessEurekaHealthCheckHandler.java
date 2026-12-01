package ar.edu.utn.frc.tup.p4.shared.config;

import com.netflix.appinfo.HealthCheckHandler;
import com.netflix.appinfo.InstanceInfo.InstanceStatus;
import org.springframework.boot.health.actuate.endpoint.HealthDescriptor;
import org.springframework.boot.health.actuate.endpoint.HealthEndpoint;
import org.springframework.boot.health.contributor.Status;

/**
 * Adapta el grupo de readiness de Actuator al estado publicado en Eureka.
 */
public final class ReadinessEurekaHealthCheckHandler implements HealthCheckHandler {

    /** Nombre del grupo de salud que determina si la API puede recibir tráfico. */
    private static final String READINESS_GROUP = "readiness";

    /** Endpoint que calcula el estado agregado del grupo. */
    private final HealthEndpoint healthEndpoint;

    /**
     * @param actuatorHealthEndpoint endpoint de salud de Actuator
     */
    public ReadinessEurekaHealthCheckHandler(final HealthEndpoint actuatorHealthEndpoint) {
        this.healthEndpoint = actuatorHealthEndpoint;
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public InstanceStatus getStatus(final InstanceStatus currentStatus) {
        HealthDescriptor readiness = healthEndpoint.healthForPath(READINESS_GROUP);
        return readiness == null ? InstanceStatus.UNKNOWN : toInstanceStatus(readiness.getStatus());
    }

    private InstanceStatus toInstanceStatus(final Status status) {
        if (Status.UP.equals(status)) {
            return InstanceStatus.UP;
        }
        if (Status.DOWN.equals(status) || Status.OUT_OF_SERVICE.equals(status)) {
            return InstanceStatus.DOWN;
        }
        return InstanceStatus.UNKNOWN;
    }

}
