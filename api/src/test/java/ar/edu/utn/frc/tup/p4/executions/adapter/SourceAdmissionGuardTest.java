package ar.edu.utn.frc.tup.p4.executions.adapter;

import ar.edu.utn.frc.tup.p4.TestOrganizationIds;

import ar.edu.utn.frc.tup.p4.shared.errors.ApiException;
import ar.edu.utn.frc.tup.p4.shared.errors.ErrorCode;
import ar.edu.utn.frc.tup.p4.executions.adapter.controller.ExecutionRejectionMapper;
import ar.edu.utn.frc.tup.p4.executions.domain.port.ProfileCatalog;
import ar.edu.utn.frc.tup.p4.executions.domain.port.QueueDepthPolicy;
import ar.edu.utn.frc.tup.p4.executions.domain.StudentExecutionLimitResult;
import ar.edu.utn.frc.tup.p4.executions.domain.port.StudentExecutionLimitPolicy;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

/**
 * Unit tests for {@link SourceAdmissionGuard}: the source path must apply the
 * same profile + per-student + queue-depth limits as the files path (PR #213).
 */
@ExtendWith(MockitoExtension.class)
@SuppressWarnings("PMD.AvoidDuplicateLiterals")
class SourceAdmissionGuardTest {

    private static final UUID ORGANIZATION_ID = TestOrganizationIds.ORGANIZATION_ID;

    @Mock
    private ProfileCatalog profileCatalog;

    @Mock
    private StudentExecutionLimitPolicy studentExecutionLimitPolicy;

    @Mock
    private QueueDepthPolicy queueDepthPolicy;

    private SourceAdmissionGuard guard;

    @BeforeEach
    void setUp() {
        guard = new SourceAdmissionGuard(profileCatalog, studentExecutionLimitPolicy, queueDepthPolicy,
                new ExecutionRejectionMapper());
    }

    @Test
    void verify_whenAllLimitsRespected_doesNotThrow() {
        when(profileCatalog.supports("java21-junit")).thenReturn(true);
        when(studentExecutionLimitPolicy.checkLimit(eq("student-1"), any(), any(), eq(ORGANIZATION_ID)))
                .thenReturn(new StudentExecutionLimitResult(true, 1, 3));
        when(queueDepthPolicy.isUnderLimit()).thenReturn(true);

        assertDoesNotThrow(() -> guard.verify("java21-junit", "student-1", "att-1", "sha-1", ORGANIZATION_ID));
    }

    @Test
    void verify_whenAttemptAndShaAreAbsent_usesOnlyTheSuppliedOrganization() {
        when(profileCatalog.supports("java21-junit")).thenReturn(true);
        when(studentExecutionLimitPolicy.checkLimit("student-1", null, null, ORGANIZATION_ID))
                .thenReturn(new StudentExecutionLimitResult(true, 1, 3));
        when(queueDepthPolicy.isUnderLimit()).thenReturn(true);

        assertDoesNotThrow(() -> guard.verify("java21-junit", "student-1", null, null, ORGANIZATION_ID));
    }

    @Test
    void verify_withOrganization_checksTheLimitInThatOrganization() {
        final UUID other = UUID.fromString("22222222-2222-4222-8222-222222222222");
        when(profileCatalog.supports("java21-junit")).thenReturn(true);
        when(studentExecutionLimitPolicy.checkLimit("student-1", "att-1", "sha-1", other))
                .thenReturn(new StudentExecutionLimitResult(true, 1, 3));
        when(queueDepthPolicy.isUnderLimit()).thenReturn(true);

        assertDoesNotThrow(() -> guard.verify("java21-junit", "student-1", "att-1", "sha-1", other));
    }

    @Test
    void verify_whenProfileUnsupported_throws422UnsupportedLanguage() {
        when(profileCatalog.supports("nope")).thenReturn(false);

        final ApiException exception = assertThrows(ApiException.class,
                () -> guard.verify("nope", "student-1", "att-1", "sha-1", ORGANIZATION_ID));

        assertEquals(HttpStatus.UNPROCESSABLE_ENTITY, exception.getStatus());
        assertEquals(ErrorCode.SANDBOX_UNSUPPORTED_LANGUAGE, exception.getCode());
    }

    @Test
    void verify_whenStudentLimitReached_throws429StudentLimitExceeded() {
        when(profileCatalog.supports("java21-junit")).thenReturn(true);
        when(studentExecutionLimitPolicy.checkLimit(eq("student-1"), any(), any(), eq(ORGANIZATION_ID)))
                .thenReturn(new StudentExecutionLimitResult(false, 3, 3));
        when(studentExecutionLimitPolicy.getRetryAfterSeconds()).thenReturn(60L);

        final ApiException exception = assertThrows(ApiException.class,
                () -> guard.verify("java21-junit", "student-1", "att-1", "sha-1", ORGANIZATION_ID));

        assertEquals(HttpStatus.TOO_MANY_REQUESTS, exception.getStatus());
        assertEquals(ErrorCode.SANDBOX_STUDENT_LIMIT_EXCEEDED, exception.getCode());
        assertEquals(60L, exception.getRetryAfterSeconds());
        assertEquals(3L, exception.getParams().get("in_flight"));
        assertEquals(3, exception.getParams().get("limit"));
    }

    @Test
    void verify_whenQueueFull_throws429WithRetryAfter() {
        when(profileCatalog.supports("java21-junit")).thenReturn(true);
        when(studentExecutionLimitPolicy.checkLimit(eq("student-1"), any(), any(), eq(ORGANIZATION_ID)))
                .thenReturn(new StudentExecutionLimitResult(true, 1, 3));
        when(queueDepthPolicy.isUnderLimit()).thenReturn(false);
        when(queueDepthPolicy.getRetryAfterSeconds()).thenReturn(30L);

        final ApiException exception = assertThrows(ApiException.class,
                () -> guard.verify("java21-junit", "student-1", "att-1", "sha-1", ORGANIZATION_ID));

        assertEquals(HttpStatus.TOO_MANY_REQUESTS, exception.getStatus());
        assertEquals(ErrorCode.SANDBOX_QUEUE_FULL, exception.getCode());
        assertEquals(30L, exception.getRetryAfterSeconds());
    }
}
