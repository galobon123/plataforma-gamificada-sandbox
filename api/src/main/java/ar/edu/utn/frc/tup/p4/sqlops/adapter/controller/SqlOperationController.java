package ar.edu.utn.frc.tup.p4.sqlops.adapter.controller;

import ar.edu.utn.frc.tup.p4.authz.RequirePermission;
import ar.edu.utn.frc.tup.p4.security.RoleExpressions;
import ar.edu.utn.frc.tup.p4.sqlcontract.SqlOperationInput;
import ar.edu.utn.frc.tup.p4.sqlcontract.SqlOperationResult;
import ar.edu.utn.frc.tup.p4.sqlcontract.SqlCancelVisible;
import ar.edu.utn.frc.tup.p4.sqlops.adapter.SqlOperationProperties;
import ar.edu.utn.frc.tup.p4.sqlops.domain.SqlWorkRecord;
import ar.edu.utn.frc.tup.p4.sqlops.usecase.SqlOperationService;
import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;
import java.time.Instant;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Internal service contract for SQL operations: students and professors never send official material directly.
 * Only services with the {@code sandbox.executions.use} scope that are also in {@code app.sql.allowed-clients}
 * are admitted; each operation is owned by the calling service, not by an organization.
 */
@RestController
@RequestMapping("${app.api.private-path}/sql/operations")
@PreAuthorize(RoleExpressions.REQUIRES_SERVICE_SCOPE)
@ApiResponses({
        @ApiResponse(responseCode = "400", description = "Invalid versioned request"),
        @ApiResponse(responseCode = "401", description = "Service identity required"),
        @ApiResponse(responseCode = "403", description = "Service is not authorized")
})
public class SqlOperationController {
    /** Response code documented for unknown operations. */
    private static final String NOT_FOUND = "404";
    /** Permission for read-only handlers. */
    private static final String READ = "sandbox.execution.read";
    /** Permission for mutating handlers. */
    private static final String WRITE = "sandbox.execution.write";
    /** Scope that admits the calling service. */
    private static final String SERVICE_SCOPE = "sandbox.executions.use";
    /** Operation use cases. */
    private final SqlOperationService operations;
    /** Explicit service allowlist. */
    private final SqlOperationProperties properties;

    /** Creates the authorized controller.
     *
     * @param service use cases
     *
     * @param settings service allowlist
     */
    public SqlOperationController(SqlOperationService service, SqlOperationProperties settings) {
        operations = service;
        properties = settings;
    }

    /** Read model without the private input material.
     *
     * @param operationId correlation
     *
     * @param state execution lifecycle state
     *
     * @param engineVersion pinned engine/policy
     *
     * @param runnerImage immutable image actually selected
     *
     * @param attempts execution attempts
     *
     * @param createdAt admission timestamp
     *
     * @param updatedAt last transition
     *
     * @param result complete filtered report, if available
     */
    @Schema(name = "SqlOperationView")
    public record SqlOperationResponse(@JsonProperty("operation_id") UUID operationId,
                       @JsonProperty("state") SqlWorkRecord.State state,
                       @JsonProperty("engine_version") String engineVersion,
                       @JsonProperty("runner_image") String runnerImage,
                       @JsonProperty("attempts") int attempts,
                       @JsonProperty("created_at") Instant createdAt,
                       @JsonProperty("updated_at") Instant updatedAt,
                       @JsonProperty("result") SqlOperationResult result) {
    }

    /** Versioned SQL capability; no remote probe or SQL execution is performed here.
     *
     * @param enabled rollout state
     *
     * @param available live compatible worker
     *
     * @param engineVersion engine/policy identity
     */
    @Schema(name = "SqlCapability")
    public record SqlCapabilityResponse(@JsonProperty("enabled") boolean enabled,
                             @JsonProperty("available") boolean available,
                             @JsonProperty("engine_version") String engineVersion) {
    }

    /** Cancels only visible work belonging to this service and context.
     * @param request authoritative attempt context
     * @param auth service identity
     * @return idempotent acknowledgment
     */
    @Operation(operationId = "cancelVisibleSql", summary = "Cancel owned visible SQL trials", responses = {
            @ApiResponse(responseCode = "204", description = "Visible cancellation recorded")
    })
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PostMapping("/cancel-visible")
    @RequirePermission(value = WRITE, serviceScopes = SERVICE_SCOPE)
    public ResponseEntity<Void> cancelVisible(@RequestBody SqlCancelVisible request, Authentication auth) {
        operations.cancelVisible(owner(auth), request.contextId());
        return ResponseEntity.noContent().build();
    }

    /**
     * @param auth service identity
     * @return capability */
    @Operation(operationId = "sqlCapability", summary = "Read compatible SQL worker availability", responses = {
            @ApiResponse(responseCode = "200", description = "Cached worker capability")
    })
    @GetMapping("/capability")
    @RequirePermission(value = READ, serviceScopes = SERVICE_SCOPE)
    public SqlCapabilityResponse capability(Authentication auth) {
        owner(auth);
        return new SqlCapabilityResponse(properties.enabled(), operations.available(), SqlOperationInput.ENGINE_VERSION);
    }

    /**
     * @param input immutable material
     * @param auth service identity
     * @return queued/current operation */
    @Operation(operationId = "createSqlOperation", summary = "Admit immutable SQL work", responses = {
            @ApiResponse(responseCode = "202", description = "Work admitted or identical operation recovered"),
            @ApiResponse(responseCode = NOT_FOUND, description = "Operation identity belongs to another service"),
            @ApiResponse(responseCode = "409", description = "Operation identity conflicts with stored material"),
            @ApiResponse(responseCode = "429", description = "Global SQL queue is full"),
            @ApiResponse(responseCode = "503", description = "SQL capability unavailable")
    })
    @ResponseStatus(HttpStatus.ACCEPTED)
    @PostMapping
    @RequirePermission(value = WRITE, serviceScopes = SERVICE_SCOPE)
    public ResponseEntity<SqlOperationResponse> create(@RequestBody SqlOperationInput input, Authentication auth) {
        return ResponseEntity.accepted().body(view(operations.create(owner(auth), input)));
    }

    /**
     * @param id operation
     * @param auth service identity
     * @return owned operation */
    @Operation(operationId = "readSqlOperation", summary = "Read owned SQL operation", responses = {
            @ApiResponse(responseCode = "200", description = "Current operation and filtered evidence"),
            @ApiResponse(responseCode = NOT_FOUND, description = "Unknown or foreign operation")
    })
    @GetMapping("/{id}")
    @RequirePermission(value = READ, serviceScopes = SERVICE_SCOPE)
    public SqlOperationResponse get(@PathVariable UUID id, Authentication auth) {
        return view(operations.get(owner(auth), id));
    }

    /**
     * @param id operation
     * @param auth service identity
     * @return cancellation acknowledgment */
    @Operation(operationId = "cancelSqlOperation", summary = "Cancel owned SQL operation", responses = {
            @ApiResponse(responseCode = "204", description = "Cancellation recorded"),
            @ApiResponse(responseCode = NOT_FOUND, description = "Unknown or foreign operation")
    })
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @DeleteMapping("/{id}")
    @RequirePermission(value = WRITE, serviceScopes = SERVICE_SCOPE)
    public ResponseEntity<Void> cancel(@PathVariable UUID id, Authentication auth) {
        operations.cancel(owner(auth), id);
        return ResponseEntity.noContent().build();
    }

    /**
     * @param id operation
     * @param auth service identity
     * @return current owned state */
    @Operation(operationId = "retrySqlOperation", summary = "Retry immutable failed SQL work", responses = {
            @ApiResponse(responseCode = "200", description = "Current owned operation"),
            @ApiResponse(responseCode = NOT_FOUND, description = "Unknown or foreign operation"),
            @ApiResponse(responseCode = "429", description = "Global SQL queue is full"),
            @ApiResponse(responseCode = "503", description = "SQL capability unavailable")
    })
    @PostMapping("/{id}/retry")
    @RequirePermission(value = WRITE, serviceScopes = SERVICE_SCOPE)
    public SqlOperationResponse retry(@PathVariable UUID id, Authentication auth) {
        String owner = owner(auth);
        operations.retry(owner, id);
        return view(operations.get(owner, id));
    }

    private String owner(Authentication authentication) {
        if (!properties.allowedClients().contains(authentication.getName())) {
            throw new AccessDeniedException("The service is not authorized for SQL operations");
        }
        return authentication.getName();
    }

    private static SqlOperationResponse view(SqlWorkRecord work) {
        return new SqlOperationResponse(work.id(), work.state(), work.input().engineVersion(), work.image(), work.attempts(),
                work.createdAt(), work.updatedAt(), work.result());
    }
}
