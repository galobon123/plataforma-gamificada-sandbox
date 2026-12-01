package ar.edu.utn.frc.tup.p4.executions.domain.port;

import ar.edu.utn.frc.tup.p4.executions.domain.ExecutionDetail;

import java.util.Optional;
import java.util.UUID;

/**
 * Consulta de lectura de una ejecución por identificador.
 */
public interface ExecutionReader {


    /** Finds an execution only inside its organization.
     * @param id execution identifier
     * @param organizationId owning organization
     * @return execution details when found in that organization
     */
    Optional<ExecutionDetail> findById(UUID id, UUID organizationId);
}
