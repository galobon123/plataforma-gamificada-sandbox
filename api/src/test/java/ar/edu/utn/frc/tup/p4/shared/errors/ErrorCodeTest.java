package ar.edu.utn.frc.tup.p4.shared.errors;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Guards the closed, stable set of error codes (issue #287, rule 8): this
 * test fails if anyone adds, removes or renames a code without it being a
 * deliberate, documented change to the catalog.
 */
class ErrorCodeTest {

    /**
     * Every code the API emits, in the platform convention (issue #287):
     * {@code SANDBOX_} for business codes, the shared generics for the HTTP
     * layer, and {@code JOB_NOT_READY} as the one exception.
     */
    private static final Set<String> DOCUMENTED_CODES = Set.of(
            "SANDBOX_UNSUPPORTED_LANGUAGE",
            "SANDBOX_MISSING_IDEMPOTENCY_KEY",
            "SANDBOX_IDEMPOTENCY_CONFLICT",
            "SANDBOX_QUEUE_FULL",
            "SANDBOX_STUDENT_LIMIT_EXCEEDED",
            "SANDBOX_EXECUTION_NOT_FOUND",
            "SANDBOX_DRY_RUN_NOT_FOUND",
            "SANDBOX_EXECUTION_NOT_REGRADABLE",
            "SANDBOX_TOKEN_EXPIRED",
            "SANDBOX_INVALID_TOKEN",
            "SANDBOX_TOKEN_ALREADY_USED",
            "SANDBOX_UNKNOWN_KEY_ID",
            "RATE_LIMITED",
            "SANDBOX_GRADING_JOB_NOT_FOUND",
            "SANDBOX_JOB_ALREADY_CLAIMED",
            "JOB_NOT_READY",
            "SANDBOX_JOB_NOT_SERVABLE",
            "SANDBOX_STALE_CLAIM",
            "SANDBOX_MANIFEST_UNAVAILABLE",
            "SANDBOX_MANIFEST_VERSION_UNSUPPORTED",
            "SANDBOX_STORED_CONFIG_UNREADABLE",
            "SANDBOX_RESULT_LENGTH_REQUIRED",
            "SANDBOX_RESULT_TOO_LARGE",
            "SANDBOX_RESULT_BODY_INCOMPLETE",
            "SANDBOX_RESULT_INVALID",
            "SANDBOX_RESULT_JOB_MISMATCH",
            "SANDBOX_PROFILE_NOT_FOUND",
            "SANDBOX_PROFILE_ALREADY_EXISTS",
            "SANDBOX_PROFILE_INVALID",
            "SANDBOX_PROFILE_IN_USE",
            "SANDBOX_INVALID_GRADING_CONFIG",
            "SANDBOX_PIPELINE_TARGET_NOT_FOUND",
            "SANDBOX_PIPELINE_TARGET_NAME_TAKEN",
            "SANDBOX_PIPELINE_TARGET_DEFAULT_PROTECTED",
            "SANDBOX_PIPELINE_TARGET_IN_USE",
            "SANDBOX_PIPELINE_TARGET_CONFLICT",
            "SANDBOX_PIPELINE_TARGET_INVALID",
            "SANDBOX_PIPELINE_TARGET_KIND_UNSUPPORTED",
            "SANDBOX_TARGET_ASSIGNMENT_LOCKED",
            "SANDBOX_TARGET_NOT_ASSIGNABLE",
            "SANDBOX_PIPELINE_TARGET_UNAVAILABLE",
            "SANDBOX_DRY_RUN_RATE_LIMITED",
            "SANDBOX_DRY_RUN_IN_PROGRESS",
            "VALIDATION_ERROR",
            "UNAUTHENTICATED",
            "FORBIDDEN",
            "ROUTE_NOT_FOUND",
            "BAD_REQUEST",
            "METHOD_NOT_ALLOWED",
            "NOT_ACCEPTABLE",
            "TIMEOUT",
            "CONFLICT",
            "PAYLOAD_TOO_LARGE",
            "UNSUPPORTED_MEDIA_TYPE",
            "SERVICE_UNAVAILABLE",
            "INTERNAL_ERROR"
    );

    @Test
    void catalogMatchesExactlyTheDocumentedSet() {
        final Set<String> actualCodes = Stream.of(ErrorCode.values())
                .map(Enum::name)
                .collect(Collectors.toSet());

        assertThat(actualCodes).containsExactlyInAnyOrderElementsOf(DOCUMENTED_CODES);
    }

    @Test
    void jobNotReadyKeepsTheNameTheGraderAgentCompares() {
        // grader-agent's GradingFlow retries on exactly this literal.
        assertThat(ErrorCode.JOB_NOT_READY.name()).isEqualTo("JOB_NOT_READY");
    }

    @Test
    void everyCodeFollowsTheConvention() {
        for (final ErrorCode code : ErrorCode.values()) {
            assertThat(code.name()).as(code.name()).matches("[A-Z][A-Z0-9]*(_[A-Z0-9]+)*");
        }
    }

    @Test
    void mapsEveryStatusTheApiProducesToItsSharedGeneric() {
        assertThat(ErrorCode.forStatus(HttpStatus.BAD_REQUEST)).isEqualTo(ErrorCode.BAD_REQUEST);
        assertThat(ErrorCode.forStatus(HttpStatus.NOT_FOUND)).isEqualTo(ErrorCode.ROUTE_NOT_FOUND);
        assertThat(ErrorCode.forStatus(HttpStatus.METHOD_NOT_ALLOWED)).isEqualTo(ErrorCode.METHOD_NOT_ALLOWED);
        assertThat(ErrorCode.forStatus(HttpStatus.NOT_ACCEPTABLE)).isEqualTo(ErrorCode.NOT_ACCEPTABLE);
        assertThat(ErrorCode.forStatus(HttpStatus.CONFLICT)).isEqualTo(ErrorCode.CONFLICT);
        assertThat(ErrorCode.forStatus(HttpStatus.PAYLOAD_TOO_LARGE)).isEqualTo(ErrorCode.PAYLOAD_TOO_LARGE);
        assertThat(ErrorCode.forStatus(HttpStatus.UNSUPPORTED_MEDIA_TYPE)).isEqualTo(ErrorCode.UNSUPPORTED_MEDIA_TYPE);
        assertThat(ErrorCode.forStatus(HttpStatus.SERVICE_UNAVAILABLE)).isEqualTo(ErrorCode.SERVICE_UNAVAILABLE);
        assertThat(ErrorCode.forStatus(HttpStatus.INTERNAL_SERVER_ERROR)).isEqualTo(ErrorCode.INTERNAL_ERROR);
    }

    @Test
    void mapsTheSecurityAndTimeoutStatusesToTheirCodes() {
        assertThat(ErrorCode.forStatus(HttpStatus.UNAUTHORIZED)).isEqualTo(ErrorCode.UNAUTHENTICATED);
        assertThat(ErrorCode.forStatus(HttpStatus.FORBIDDEN)).isEqualTo(ErrorCode.FORBIDDEN);
        assertThat(ErrorCode.forStatus(HttpStatus.REQUEST_TIMEOUT)).isEqualTo(ErrorCode.TIMEOUT);
        assertThat(ErrorCode.forStatus(HttpStatus.TOO_MANY_REQUESTS)).isEqualTo(ErrorCode.RATE_LIMITED);
    }

    @Test
    void closesEveryOtherStatusByItsClass() {
        for (final HttpStatus status : HttpStatus.values()) {
            if (status.isError()) {
                assertThat(ErrorCode.forStatus(status)).as(status.name()).isNotNull();
            }
        }
        assertThat(ErrorCode.forStatus(HttpStatus.GONE)).isEqualTo(ErrorCode.BAD_REQUEST);
        assertThat(ErrorCode.forStatus(HttpStatus.GATEWAY_TIMEOUT)).isEqualTo(ErrorCode.INTERNAL_ERROR);
    }
}
