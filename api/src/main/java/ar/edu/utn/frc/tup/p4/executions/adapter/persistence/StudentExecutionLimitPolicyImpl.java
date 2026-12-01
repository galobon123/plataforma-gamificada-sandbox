package ar.edu.utn.frc.tup.p4.executions.adapter.persistence;

import ar.edu.utn.frc.tup.p4.executions.domain.StudentExecutionLimitResult;
import ar.edu.utn.frc.tup.p4.executions.domain.port.StudentExecutionLimitPolicy;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.UUID;

/**
 * Implementación real de {@link StudentExecutionLimitPolicy} (T-01-14, HU-12.1-T3).
 * El tope es de entregas simultáneas distintas en vuelo (pares attempt_id, source_sha
 * con jobs PENDING, DISPATCHED o RUNNING y no dry-run), no un rate limit
 * de requests por segundo ni un tope a evaluaciones concurrentes de la misma entrega.
 */
@Component
public class StudentExecutionLimitPolicyImpl implements StudentExecutionLimitPolicy {

    /** Tiempo sugerido de espera por defecto en segundos para Retry-After. */
    private static final long DEFAULT_RETRY_AFTER_SECONDS = 60L;

    /** Repositorio Spring Data usado para contar entregas en vuelo del alumno. */
    private final SpringDataExecutionRepository springDataRepository;

    /** Tope configurable de entregas simultáneas por alumno. */
    private final int studentLimit;

    /** Tiempo sugerido de espera en segundos para Retry-After. */
    private final long retryAfterSeconds;

    /**
     * @param springDataExecutionRepository el repositorio Spring Data
     * @param maxSimultaneousExecutions tope de entregas simultáneas por alumno
     * @param retryAfter tiempo sugerido de espera en segundos para Retry-After
     */
    @org.springframework.beans.factory.annotation.Autowired
    public StudentExecutionLimitPolicyImpl(
            final SpringDataExecutionRepository springDataExecutionRepository,
            @Value("${app.execution.student-limit:3}") final int maxSimultaneousExecutions,
            @Value("${app.execution.student-limit-retry-after-seconds:60}") final long retryAfter) {
        if (maxSimultaneousExecutions <= 0) {
            throw new IllegalArgumentException("maxSimultaneousExecutions must be positive");
        }
        if (retryAfter <= 0) {
            throw new IllegalArgumentException("retryAfterSeconds must be positive");
        }
        this.springDataRepository = springDataExecutionRepository;
        this.studentLimit = maxSimultaneousExecutions;
        this.retryAfterSeconds = retryAfter;
    }

    /**
     * Constructor para pruebas sin especificar retry-after (usa default 60s).
     *
     * @param springDataExecutionRepository el repositorio Spring Data
     * @param maxSimultaneousExecutions tope de entregas simultáneas por alumno
     */
    public StudentExecutionLimitPolicyImpl(
            final SpringDataExecutionRepository springDataExecutionRepository,
            final int maxSimultaneousExecutions) {
        this(springDataExecutionRepository, maxSimultaneousExecutions, DEFAULT_RETRY_AFTER_SECONDS);
    }

    /**
     * {@inheritDoc}
     *
     * <p>Same rule as the legacy check, but the advisory lock and both counts are scoped to the organization,
     * so one organization's submissions never consume another one's quota.
     */
    @Override
    public StudentExecutionLimitResult checkLimit(final String studentId, final String attemptId,
                                                  final String sourceSha, final UUID organizationId) {
        springDataRepository.acquireOrganizationStudentExecutionLock(organizationId, studentId);

        final long inFlightCount = springDataRepository.countDistinctInFlightSubmissionsByOrganizationIdAndStudentId(
                organizationId, studentId);
        if (attemptId != null && sourceSha != null
                && springDataRepository.isSubmissionInFlightInOrganization(
                        organizationId, studentId, attemptId, sourceSha)) {
            return new StudentExecutionLimitResult(true, inFlightCount, studentLimit);
        }
        return new StudentExecutionLimitResult(inFlightCount < studentLimit, inFlightCount, studentLimit);
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public long getRetryAfterSeconds() {
        return retryAfterSeconds;
    }
}
