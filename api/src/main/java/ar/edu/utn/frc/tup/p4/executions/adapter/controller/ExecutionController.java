package ar.edu.utn.frc.tup.p4.executions.adapter.controller;

import ar.edu.utn.frc.tup.p4.authz.RequirePermission;
import ar.edu.utn.frc.tup.p4.security.RoleExpressions;
import ar.edu.utn.frc.tup.p4.shared.errors.ErrorCode;
import ar.edu.utn.frc.tup.p4.executions.adapter.ExecutionApplicationService;
import ar.edu.utn.frc.tup.p4.executions.domain.ExecutionAccepted;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.headers.Header;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotBlank;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/**
 * REST adapter for requesting (HU-1.1) and querying (HU-04) executions. These
 * service routes require the explicitly declared execution scope.
 */
@RestController
@RequestMapping("${app.api.private-path}/executions")
public class ExecutionController {

    /** Header with the idempotency key (step 0). */
    private static final String IDEMPOTENCY_KEY_HEADER = "Idempotency-Key";

    /**
     * Tope del header {@code Idempotency-Key}, el varchar(100) de la columna
     * {@code executions.idempotency_key} (V1): una clave excesiva se rechaza
     * en el controlador y no llega a ser un 500 de la base (issue #214, pt. 5).
     */
    private static final int IDEMPOTENCY_KEY_MAX_LENGTH = 100;

    /** Maximum number of summaries a single request can retrieve. */
    private static final int MAX_PAGE_SIZE = 100;

    /** Maximum attempt id length, matching grading_job.attempt_id. */
    private static final int ATTEMPT_ID_MAX_LENGTH = 100;

    /** Read use case for a paginated attempt history. */
    private final ListExecutionsQuery listExecutionsQuery;

    /** Direct read use case for an execution. */
    private final GetExecutionQuery getExecutionQuery;

    /** Transactional boundary that wraps the execution flow. */
    private final ExecutionApplicationService applicationService;

    /** Maps a validation rejection to the documented ApiException. */
    private final ExecutionRejectionMapper rejectionMapper;

    /**
     * @param listQuery the paginated attempt read use case
     * @param getExecutionQueryService the read use case
     * @param executionApplicationService the transactional boundary for the flow
     * @param executionRejectionMapper maps rejections to ApiException
     */
    public ExecutionController(final GetExecutionQuery getExecutionQueryService,
                                final ExecutionApplicationService executionApplicationService,
                                final ExecutionRejectionMapper executionRejectionMapper,
                                final ListExecutionsQuery listQuery) {
        this.listExecutionsQuery = listQuery;
        this.getExecutionQuery = getExecutionQueryService;
        this.applicationService = executionApplicationService;
        this.rejectionMapper = executionRejectionMapper;
    }

    /**
     * @param attemptId exact attempt identifier, required
     * @param page zero-based page
     * @param size bounded page size
     * @return execution summaries, excluding dry-runs
     */
    @Operation(summary = "List executions of an attempt", responses = {
            @ApiResponse(responseCode = "200", description = "Page of normal executions",
                    content = @Content(schema = @Schema(implementation = ExecutionPageResponse.class))),
            @ApiResponse(responseCode = "400", description = "Invalid or missing pagination/attempt parameters"),
            @ApiResponse(responseCode = "401", description = "Missing identity headers (UNAUTHENTICATED)"),
            @ApiResponse(responseCode = "403", description = "No approved service scope is declared (FORBIDDEN)")
    })
    @GetMapping
    @RequirePermission(value = "sandbox.execution.read", serviceScopes = "sandbox.executions.use")
    @PreAuthorize(RoleExpressions.REQUIRES_SERVICE_SCOPE)
    public ExecutionPageResponse list(
            @RequestParam("attempt_id") @NotBlank @Size(max = ATTEMPT_ID_MAX_LENGTH) final String attemptId,
            @RequestParam(defaultValue = "0") @Min(0) final int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(MAX_PAGE_SIZE) final int size) {
        return listExecutionsQuery.byAttempt(attemptId, page, size);
    }

    /**
     * @param id execution identifier
     * @return the state and, when terminal, the raw result
     */
    @Operation(summary = "Query an execution (HU-04)", responses = {
            @ApiResponse(responseCode = "200", description = "Execution found",
                    content = @Content(schema = @Schema(implementation = ExecutionResponse.class))),
            @ApiResponse(responseCode = "401",
                    description = "Missing identity headers (UNAUTHENTICATED)"),
            @ApiResponse(responseCode = "403",
                    description = "No approved service scope is declared (FORBIDDEN)"),
            @ApiResponse(responseCode = "404", description = "Execution not found"),
            @ApiResponse(responseCode = "500",
                    description = "Internal error, e.g. corrupt stored reports column")
    })
    @GetMapping("/{id}")
    @RequirePermission(value = "sandbox.execution.read", serviceScopes = "sandbox.executions.use")
    @PreAuthorize(RoleExpressions.REQUIRES_SERVICE_SCOPE)
    public ExecutionResponse get(@PathVariable final String id) {
        return getExecutionQuery.byId(id);
    }

    /**
     * @param request the deserialized request body
     * @param idempotencyKey the Idempotency-Key header, may be absent
     * @return 202 with the accepted execution state (HU-1.1-T3)
     * @throws ar.edu.utn.frc.tup.p4.shared.errors.ApiException when the flow rejects
     */
    @Operation(summary = "Request an execution (HU-1.1-T3/T4)", responses = {
            @ApiResponse(responseCode = "202", description = "Accepted; execution queued",
                    content = @Content(schema = @Schema(implementation = ExecutionAcceptedResponse.class))),
            @ApiResponse(responseCode = "401",
                    description = "Missing identity headers (UNAUTHENTICATED)"),
            @ApiResponse(responseCode = "400",
                    description = "Invalid or unreadable request body or parameters (VALIDATION_ERROR)"),
            @ApiResponse(responseCode = "403",
                    description = "No approved service scope is declared (FORBIDDEN)"),
            @ApiResponse(responseCode = "409",
                    description = "Idempotency-Key already used with a different payload"),
            @ApiResponse(responseCode = "422",
                    description = "Missing Idempotency-Key or unsupported profile"),
            @ApiResponse(responseCode = "429",
                    description = "Per-student execution limit or queue depth reached",
                    headers = @Header(name = "Retry-After", description = "Suggested wait in seconds",
                            schema = @Schema(type = "integer")))
    })
    @PostMapping
    @ResponseStatus(HttpStatus.ACCEPTED)
    @RequirePermission(value = "sandbox.execution.write", serviceScopes = "sandbox.executions.use")
    @PreAuthorize(RoleExpressions.REQUIRES_SERVICE_SCOPE)
    public ExecutionAcceptedResponse create(@Valid @RequestBody final CreateExecutionRequest request,
            @RequestHeader(value = IDEMPOTENCY_KEY_HEADER, required = false)
            @Size(max = IDEMPOTENCY_KEY_MAX_LENGTH) final String idempotencyKey) {
        final String key = idempotencyKey == null || idempotencyKey.isBlank()
                ? keyFromEvaluationRef(request) : idempotencyKey;
        if (key == null || key.isBlank()) {
            throw rejectionMapper.toApiException(ErrorCode.SANDBOX_MISSING_IDEMPOTENCY_KEY);
        }
        final ExecutionAccepted accepted = applicationService.acceptSource(request, key);
        return ExecutionAcceptedResponse.from(accepted);
    }

    /**
     * HU-12.2-T2 (D49): without the header, the evaluation_ref stands in as the idempotency key. The key is
     * scoped to the submission because {@code executions.idempotency_key} is unique across all of them: the same
     * ref on another submission must not collide.
     *
     * @param request the validated execution request
     * @return the derived key, or {@code null} when the request carries no ref
     */
    private static String keyFromEvaluationRef(final CreateExecutionRequest request) {
        if (request.evaluationRef() == null) {
            return null;
        }
        try {
            final byte[] digest = MessageDigest.getInstance("SHA-256").digest(
                    (request.attemptId() + '\0' + request.source().sha() + '\0' + request.evaluationRef())
                            .getBytes(StandardCharsets.UTF_8));
            return "eval:" + HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is guaranteed by every JVM", e);
        }
    }
}
