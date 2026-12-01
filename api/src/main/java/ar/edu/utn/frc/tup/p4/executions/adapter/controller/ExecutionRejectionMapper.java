package ar.edu.utn.frc.tup.p4.executions.adapter.controller;

import ar.edu.utn.frc.tup.p4.shared.errors.ApiException;
import ar.edu.utn.frc.tup.p4.shared.errors.ErrorCode;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.util.Map;

/**
 * Mapea un rechazo de admision o idempotencia al {@link ApiException}
 * documentado en 06-api.md: {@link ErrorCode} no lleva el status HTTP.
 */
@Component
public class ExecutionRejectionMapper {

    /**
     * Status HTTP documentado para cada codigo alcanzable por la admision
     * o la idempotencia del camino source.
     */
    private static final Map<ErrorCode, HttpStatus> STATUS_BY_CODE = Map.of(
            ErrorCode.SANDBOX_UNSUPPORTED_LANGUAGE, HttpStatus.UNPROCESSABLE_ENTITY,
            ErrorCode.SANDBOX_MISSING_IDEMPOTENCY_KEY, HttpStatus.UNPROCESSABLE_ENTITY,
            ErrorCode.SANDBOX_IDEMPOTENCY_CONFLICT, HttpStatus.CONFLICT,
            ErrorCode.SANDBOX_STUDENT_LIMIT_EXCEEDED, HttpStatus.TOO_MANY_REQUESTS,
            ErrorCode.SANDBOX_QUEUE_FULL, HttpStatus.TOO_MANY_REQUESTS,
            ErrorCode.SANDBOX_EXECUTION_NOT_REGRADABLE, HttpStatus.CONFLICT);

    /**
     * @param code el codigo de rechazo
     * @return la excepcion con el status HTTP documentado para ese codigo
     * @throws IllegalStateException si el codigo no es alcanzable
     */
    public ApiException toApiException(final ErrorCode code) {
        return toApiException(code, null, Map.of());
    }

    /**
     * @param code el codigo de rechazo
     * @param retryAfterSeconds tiempo sugerido de espera en segundos, si aplica
     * @return la excepcion con el status HTTP documentado para ese codigo
     * @throws IllegalStateException si el codigo no es alcanzable
     */
    public ApiException toApiException(final ErrorCode code, final Long retryAfterSeconds) {
        return toApiException(code, retryAfterSeconds, Map.of());
    }

    /**
     * @param code el codigo de rechazo
     * @param params datos variables del rechazo, que viajan en {@code params}
     *               y no dentro del detail (issue #287)
     * @return la excepcion con el status HTTP documentado para ese codigo
     * @throws IllegalStateException si el codigo no es alcanzable
     */
    public ApiException toApiException(final ErrorCode code, final Map<String, Object> params) {
        return toApiException(code, null, params);
    }

    /**
     * @param code el codigo de rechazo
     * @param detail mensaje de detalle personalizado
     * @param params datos variables del rechazo
     * @return la excepcion con el status HTTP documentado para ese codigo y el detalle provisto
     * @throws IllegalStateException si el codigo no es alcanzable
     */
    public ApiException toApiExceptionWithDetail(final ErrorCode code, final String detail,
                                                 final Map<String, Object> params) {
        final HttpStatus status = STATUS_BY_CODE.get(code);
        if (status == null) {
            throw new IllegalStateException("Codigo de error no alcanzable: " + code);
        }
        return new ApiException(status, code, detail != null ? detail : detailFor(code), null, params);
    }

    /**
     * @param code el codigo de rechazo
     * @param retryAfterSeconds tiempo sugerido de espera en segundos, si aplica
     * @param params datos variables del rechazo, que viajan en {@code params}
     *               y no dentro del detail (issue #287)
     * @return la excepcion con el status HTTP documentado para ese codigo
     * @throws IllegalStateException si el codigo no es alcanzable
     */
    public ApiException toApiException(final ErrorCode code, final Long retryAfterSeconds,
            final Map<String, Object> params) {
        final HttpStatus status = STATUS_BY_CODE.get(code);
        if (status == null) {
            throw new IllegalStateException(
                    "Codigo de error no alcanzable: " + code);
        }
        return new ApiException(status, code, detailFor(code), retryAfterSeconds, params);
    }

    private String detailFor(final ErrorCode code) {
        return switch (code) {
            case SANDBOX_UNSUPPORTED_LANGUAGE -> "The requested profile is not in the catalog.";
            case SANDBOX_MISSING_IDEMPOTENCY_KEY -> "The Idempotency-Key header is missing.";
            case SANDBOX_IDEMPOTENCY_CONFLICT -> "The idempotency key was already used with different content.";
            case SANDBOX_STUDENT_LIMIT_EXCEEDED -> "The student reached their concurrent executions limit.";
            case SANDBOX_QUEUE_FULL -> "The execution queue reached its depth limit.";
            case SANDBOX_EXECUTION_NOT_REGRADABLE -> "Only an execution in INTERNAL_ERROR can be re-run.";
            default -> "Validation error.";
        };
    }
}
