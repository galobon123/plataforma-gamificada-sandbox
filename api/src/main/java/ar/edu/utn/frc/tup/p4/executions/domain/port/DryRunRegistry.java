package ar.edu.utn.frc.tup.p4.executions.domain.port;

import ar.edu.utn.frc.tup.p4.executions.domain.DryRunDraft;
import ar.edu.utn.frc.tup.p4.executions.domain.DryRunView;

import java.util.Optional;
import java.util.UUID;

/**
 * Alta del job de un dry-run (HU-9.2-T3) y su lectura (HU-9.2-T6). Participa
 * de la transacción de quien llama. Insertar el job es despachar: el
 * coordinador toma cualquier PENDING.
 */
public interface DryRunRegistry {

    /**
     * Inserta un job PENDING marcado como dry-run, sin fila en
     * {@code executions}.
     * @param draft el dry-run validado
     */
    void insertPending(DryRunDraft draft);


    /** Reads a dry-run only inside the caller's organization.
     * @param dryRunId dry-run identifier
     * @param organizationId owning organization
     * @return view when found in the organization
     */
    Optional<DryRunView> findById(UUID dryRunId, UUID organizationId);
}
