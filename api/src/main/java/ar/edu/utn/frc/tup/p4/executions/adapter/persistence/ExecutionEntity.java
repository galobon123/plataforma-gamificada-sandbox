package ar.edu.utn.frc.tup.p4.executions.adapter.persistence;

import ar.edu.utn.frc.tup.p4.executions.domain.Execution;
import ar.edu.utn.frc.tup.p4.executions.domain.ExecutionIdentity;
import ar.edu.utn.frc.tup.p4.executions.domain.ExecutionSnapshot;
import ar.edu.utn.frc.tup.p4.executions.domain.ExecutionStatus;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * JPA row for the executions table.
 */
@Entity
@Table(name = "executions")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ExecutionEntity {

    /** Maximum size of a W3C traceparent header. */
    private static final int TRACEPARENT_MAX_LENGTH = 55;

    /** Maximum size retained for the request identifier. */
    private static final int REQUEST_ID_MAX_LENGTH = 64;

    /** Identificador de la ejecución. */
    @Id
    private UUID id;

    /** Idempotency-Key header. */
    @Column(name = "idempotency_key", nullable = false)
    private String idempotencyKey;

    /** SHA-256 fingerprint of the request. */
    @Column(name = "request_fingerprint", nullable = false)
    private String requestFingerprint;

    /** Profile id. */
    @Column(name = "profile_id", nullable = false)
    private String profileId;

    /** Correlación del alumno. */
    @Column(name = "student_id", nullable = false)
    private String studentId;

    /** Correlación del curso. */
    @Column(name = "course_id", nullable = false)
    private String courseId;

    /** Owning organization. */
    @Column(name = "organization_id", nullable = false)
    private UUID organizationId;

    /** Request traceparent retained for the completion event. */
    @Column(name = "traceparent", length = TRACEPARENT_MAX_LENGTH)
    private String traceparent;

    /** Request identifier retained for the completion event. */
    @Column(name = "request_id", length = REQUEST_ID_MAX_LENGTH)
    private String requestId;

    /** Estado técnico actual. */
    @Setter
    @Column(nullable = false)
    private String status;

    /**
     * Cuándo se insertó la fila (V1: {@code DEFAULT CURRENT_TIMESTAMP}); de solo
     * lectura — el orden oldest first del barrido canario la lee de la fila
     * porque la fecha no viaja en el agregado de dominio (revisión del PR #115).
     * {@code columnDefinition} replica el default de V1 en el DDL que Hibernate
     * genera para los tests de H2: el INSERT no la lleva ({@code insertable =
     * false}) y sin default la columna NOT NULL rechazaría la fila.
     */
    @Column(name = "created_at", nullable = false, insertable = false, updatable = false,
            columnDefinition = "TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP")
    private Instant createdAt;

    /** Salida estándar cruda, disponible en estados terminales. */
    @Setter
    @Column
    private String stdout;

    /** Salida de error cruda, disponible en estados terminales. */
    @Setter
    @Column
    private String stderr;

    /**
     * Reportes crudos de la herramienta, almacenados como arreglo JSON con
     * objetos {@code {"name", "content"}}, con el contenido en base64.
     */
    @Setter
    @Column
    private String reports;

    /** Código de salida crudo de la herramienta del perfil. */
    @Setter
    @Column(name = "tool_exit_code")
    private Integer toolExitCode;

    /**
     * @param execution el agregado de dominio
     * @return la fila JPA equivalente
     */
    public static ExecutionEntity fromDomain(Execution execution) {
        ExecutionEntity entity = new ExecutionEntity();
        entity.id = UUID.fromString(execution.getId());
        entity.idempotencyKey = execution.getIdempotencyKey();
        entity.requestFingerprint = execution.getBundleFingerprint();
        entity.profileId = execution.getProfileId();
        entity.studentId = execution.getStudentId();
        entity.courseId = execution.getCourseId();
        entity.organizationId = Objects.requireNonNull(execution.getOrganizationId(), "organizationId");
        entity.traceparent = execution.getTraceparent();
        entity.requestId = execution.getRequestId();
        entity.status = execution.getStatus().name();
        return entity;
    }

    /**
     * @return el agregado de dominio
     */
    public Execution toDomain() {
        return Execution.reconstitute(new ExecutionSnapshot(
                id.toString(),
                new ExecutionIdentity(idempotencyKey, profileId, studentId, courseId,
                        organizationId, traceparent, requestId),
                requestFingerprint,
                ExecutionStatus.valueOf(status)));
    }
}
