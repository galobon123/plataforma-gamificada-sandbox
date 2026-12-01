package ar.edu.utn.frc.tup.p4.executions.domain.port;

import ar.edu.utn.frc.tup.p4.executions.domain.StudentExecutionLimitResult;
import java.util.UUID;

/**
 * Tope de entregas simultáneas por alumno (HU-12.1-T3).
 */
public interface StudentExecutionLimitPolicy {




    /** Checks the student limit of a submission within an organization.
     * @param studentId student identifier
     * @param attemptId attempt identifier
     * @param sourceSha source git SHA
     * @param organizationId owning organization
     * @return concurrency result for the student in that organization
     */
    StudentExecutionLimitResult checkLimit(String studentId, String attemptId, String sourceSha, UUID organizationId);

    /** Checks the student limit within an organization.
     * @param studentId student identifier
     * @param organizationId owning organization
     * @return concurrency result for the student in that organization
     */
    default StudentExecutionLimitResult checkLimit(final String studentId, final UUID organizationId) {
        return checkLimit(studentId, null, null, organizationId);
    }

    /**
     * @return tiempo sugerido de espera en segundos para el header Retry-After
     */
    long getRetryAfterSeconds();


}
