package ar.edu.utn.frc.tup.p4.executions.adapter;

import ar.edu.utn.frc.tup.p4.shared.errors.ErrorCode;
import ar.edu.utn.frc.tup.p4.executions.adapter.controller.ExecutionRejectionMapper;
import ar.edu.utn.frc.tup.p4.executions.domain.port.ProfileCatalog;
import ar.edu.utn.frc.tup.p4.executions.domain.port.QueueDepthPolicy;
import ar.edu.utn.frc.tup.p4.executions.domain.StudentExecutionLimitResult;
import ar.edu.utn.frc.tup.p4.executions.domain.port.StudentExecutionLimitPolicy;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.UUID;

/**
 * Admisión del camino {@code source} (HU-1.1-T3): aplica a los pares nuevos
 * los topes que tenía el camino {@code files[]} (retirado, issue 205); el replay por par ya resolvió
 * los ya aceptados (issue #214, pt. 3). Sin esto un POST en loop con
 * {@code attempt_id} distintos crea N {@code grading_job} PENDING y cada uno
 * despacha una corrida de CI. Los replays por clave y por par se resuelven
 * ANTES (en {@link ExecutionApplicationService}).
 */
@Component
public class SourceAdmissionGuard {

    /** Catálogo cerrado de perfiles (mismo criterio que {@code ProfileCatalogStep}). */
    private final ProfileCatalog profileCatalog;

    /** Tope de ejecuciones en vuelo por alumno ({@code StudentConcurrencyLimitStep}). */
    private final StudentExecutionLimitPolicy studentExecutionLimitPolicy;

    /** Tope de profundidad de cola con Retry-After ({@code QueueDepthLimitStep}). */
    private final QueueDepthPolicy queueDepthPolicy;

    /** Mapeo {@link ErrorCode} a status HTTP documentado (mismo del camino files). */
    private final ExecutionRejectionMapper rejectionMapper;

    /**
     * @param catalog catálogo de perfiles soportados
     * @param studentLimit tope de ejecuciones en vuelo por alumno
     * @param queueDepth tope de profundidad de cola
     * @param mapper mapeo de códigos de error a status HTTP
     */
    public SourceAdmissionGuard(final ProfileCatalog catalog,
                                final StudentExecutionLimitPolicy studentLimit,
                                final QueueDepthPolicy queueDepth,
                                final ExecutionRejectionMapper mapper) {
        this.profileCatalog = catalog;
        this.studentExecutionLimitPolicy = studentLimit;
        this.queueDepthPolicy = queueDepth;
        this.rejectionMapper = mapper;
    }

    /**
     * Verifies profile, per-student limit and queue depth within the owning organization, in that order.
     *
     * @param profileId requested execution profile
     * @param studentId requesting student
     * @param attemptId attempt correlation
     * @param sourceSha source code SHA
     * @param organizationId owning organization
     * @throws ar.edu.utn.frc.tup.p4.shared.errors.ApiException if a limit is reached
     */
    public void verify(final String profileId, final String studentId, final String attemptId,
                       final String sourceSha, final UUID organizationId) {
        if (!profileCatalog.supports(profileId)) {
            throw rejectionMapper.toApiException(ErrorCode.SANDBOX_UNSUPPORTED_LANGUAGE, Map.of("profileId", profileId));
        }
        final StudentExecutionLimitResult studentLimit = studentExecutionLimitPolicy.checkLimit(
                studentId, attemptId, sourceSha, organizationId);
        if (!studentLimit.isUnderLimit()) {
            throw rejectionMapper.toApiException(
                    ErrorCode.SANDBOX_STUDENT_LIMIT_EXCEEDED,
                    studentExecutionLimitPolicy.getRetryAfterSeconds(),
                    Map.of("in_flight", studentLimit.inFlight(), "limit", studentLimit.limit()));
        }
        if (!queueDepthPolicy.isUnderLimit()) {
            throw rejectionMapper.toApiException(ErrorCode.SANDBOX_QUEUE_FULL, queueDepthPolicy.getRetryAfterSeconds());
        }
    }

}
