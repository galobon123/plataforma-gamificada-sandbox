package ar.edu.utn.frc.tup.p4.executions.adapter.persistence;

import ar.edu.utn.frc.tup.p4.executions.domain.ExecutionDetail;
import ar.edu.utn.frc.tup.p4.executions.domain.ExecutionStatus;
import ar.edu.utn.frc.tup.p4.executions.domain.port.ExecutionReader;
import org.springframework.stereotype.Component;

import java.util.Optional;
import java.util.UUID;

/**
 * Adaptador de lectura sobre el repositorio Spring Data de ejecuciones.
 */
@Component
public class ExecutionReaderAdapter implements ExecutionReader {

    /** Repositorio Spring Data de ejecuciones. */
    private final SpringDataExecutionRepository repository;

    /**
     * @param springDataRepository repositorio Spring Data
     */
    public ExecutionReaderAdapter(final SpringDataExecutionRepository springDataRepository) {
        this.repository = springDataRepository;
    }

    /** Finds execution details only within the requested organization.
     * @param id execution identifier
     * @param organizationId owning organization
     * @return matching execution details, if present
     */
    @Override
    public Optional<ExecutionDetail> findById(final UUID id, final UUID organizationId) {
        return repository.findByIdAndOrganizationId(id, organizationId).map(this::toDetail);
    }

    private ExecutionDetail toDetail(final ExecutionEntity entity) {
        return new ExecutionDetail(
                entity.getId(),
                ExecutionStatus.valueOf(entity.getStatus()),
                entity.getStdout(),
                entity.getStderr(),
                entity.getReports(),
                entity.getToolExitCode());
    }
}
