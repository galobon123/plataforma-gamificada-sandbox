package ar.edu.utn.frc.tup.p4.executions.adapter.controller;

import ar.edu.utn.frc.tup.p4.shared.errors.ApiException;
import ar.edu.utn.frc.tup.p4.shared.errors.ErrorCode;
import ar.edu.utn.frc.tup.p4.executions.domain.ExecutionDetail;
import ar.edu.utn.frc.tup.p4.executions.domain.port.ExecutionReader;
import ar.edu.utn.frc.tup.p4.executions.domain.port.GradingJobLookup;
import ar.edu.utn.frc.tup.p4.authz.OrganizationContext;
import ar.edu.utn.frc.tup.p4.executions.domain.GradingJobView;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Lectura directa de una ejecución sobre la tabla {@code executions}
 * (T-04-01, CA1): sin pasar por el agregado de dominio de escritura. En el
 * camino nuevo (HU-2.1-T4) responde el job de {@code grading_job} y esta
 * consulta queda como respaldo de las ejecuciones históricas creadas con
 * {@code files[]} (retirado, issue 205), que siguen siendo legibles.
 */
@Service
public class GetExecutionQuery {

    /** Lector de ejecuciones usado para la lectura directa. */
    private final ExecutionReader executionReader;

    /** Jobs del camino nuevo; su fila marca que la ejecución es de HU-1.1. */
    private final GradingJobLookup gradingJobLookup;

    /** Resolves the caller's organization before reading execution data. */
    private final OrganizationContext organizationContext;

    /** Creates the query with organization context.
     * @param reader execution read port
     * @param jobLookup grading job read port
     * @param orgContext organization context resolver
     */
    @org.springframework.beans.factory.annotation.Autowired
    public GetExecutionQuery(final ExecutionReader reader, final GradingJobLookup jobLookup,
                             final OrganizationContext orgContext) {
        this.executionReader = reader;
        this.gradingJobLookup = jobLookup;
        this.organizationContext = orgContext;
    }

    /**
     * Lee el camino nuevo en grading_job y el actual en executions (T4).
     * @param executionId identificador de la ejecución consultada
     * @return la respuesta equivalente, con o sin resultado según la fase
     * @throws ApiException 404 SANDBOX_EXECUTION_NOT_FOUND (HU-03 CA5, HU-04 CA4)
     */
    public ExecutionResponse byId(final String executionId) {
        final UUID parsedId = parse(executionId);
        final UUID organizationId = organizationContext.currentOrganizationId();
        final Optional<GradingJobView> job = gradingJobLookup.findByExecutionId(parsedId, organizationId);
        if (job.isPresent()) {
            return ExecutionResponse.from(job.get());
        }
        final ExecutionDetail detail = executionReader.findById(parsedId, organizationId)
                .orElseThrow(() -> notFound(executionId));
        return ExecutionResponse.from(detail);
    }

    private UUID parse(final String executionId) {
        try {
            return UUID.fromString(executionId);
        } catch (IllegalArgumentException ex) {
            final ApiException malformed = notFound(executionId);
            malformed.initCause(ex);
            throw malformed;
        }
    }

    private ApiException notFound(final String executionId) {
        return new ApiException(HttpStatus.NOT_FOUND, ErrorCode.SANDBOX_EXECUTION_NOT_FOUND,
                "No execution exists with that identifier.", null, Map.of("executionId", executionId));
    }
}
