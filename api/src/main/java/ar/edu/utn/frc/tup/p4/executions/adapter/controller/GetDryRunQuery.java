package ar.edu.utn.frc.tup.p4.executions.adapter.controller;

import ar.edu.utn.frc.tup.p4.executions.domain.DryRunView;
import ar.edu.utn.frc.tup.p4.executions.domain.port.DryRunRegistry;
import ar.edu.utn.frc.tup.p4.authz.OrganizationContext;
import ar.edu.utn.frc.tup.p4.security.RoleAccess;
import ar.edu.utn.frc.tup.p4.shared.errors.ApiException;
import ar.edu.utn.frc.tup.p4.shared.errors.ErrorCode;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;

import java.util.Map;
import java.util.UUID;

/**
 * Lectura de un dry-run para su GET (HU-9.2-T6, Fix #415), gemela de
 * {@link GetExecutionQuery}: un id mal formado, desconocido, de una entrega
 * real o de otro docente responde 404 (SANDBOX_DRY_RUN_NOT_FOUND) para no
 * revelar la existencia del UUID.
 */
@Service
public class GetDryRunQuery {

    /** Lectura de los dry-runs, con el puntaje por suite ya recalculado. */
    private final DryRunRegistry registry;

    /** Evaluador de roles para verificar acceso de administrador. */
    private final RoleAccess roleAccess;

    /** Resolves the current organization before querying the stored row. */
    private final OrganizationContext organizationContext;

    /** Creates the query with organization scoping.
     * @param dryRunRegistry dry-run read port
     * @param access role evaluator for teachers and administrators
     * @param orgContext organization context resolver
     */
    @org.springframework.beans.factory.annotation.Autowired
    public GetDryRunQuery(final DryRunRegistry dryRunRegistry, final RoleAccess access,
                          final OrganizationContext orgContext) {
        this.registry = dryRunRegistry;
        this.roleAccess = access;
        this.organizationContext = orgContext;
    }

    /**
     * @param dryRunId identificador del dry-run, tal cual llegó en la ruta
     * @param authentication la identidad autenticada del llamador
     * @return la respuesta según el estado del job
     * @throws ApiException 404 SANDBOX_DRY_RUN_NOT_FOUND
     */
    public DryRunResponse byId(final String dryRunId, final Authentication authentication) {
        final UUID parsedId = parse(dryRunId);
        final DryRunView view = registry.findById(parsedId, organizationContext.currentOrganizationId())
                .orElseThrow(() -> notFound(dryRunId));

        if (!canAccess(view, authentication)) {
            throw notFound(dryRunId);
        }

        return DryRunResponse.from(view);
    }

    private boolean canAccess(final DryRunView view, final Authentication authentication) {
        return roleAccess.isAdmin(authentication)
                || (authentication != null && authentication.getName() != null
                && authentication.getName().equals(view.requestedBy()));
    }

    private UUID parse(final String dryRunId) {
        try {
            return UUID.fromString(dryRunId);
        } catch (IllegalArgumentException ex) {
            final ApiException malformed = notFound(dryRunId);
            malformed.initCause(ex);
            throw malformed;
        }
    }

    private ApiException notFound(final String dryRunId) {
        return new ApiException(HttpStatus.NOT_FOUND, ErrorCode.SANDBOX_DRY_RUN_NOT_FOUND,
                "No dry run exists with that identifier.", null,
                Map.of("dryRunId", dryRunId));
    }
}
