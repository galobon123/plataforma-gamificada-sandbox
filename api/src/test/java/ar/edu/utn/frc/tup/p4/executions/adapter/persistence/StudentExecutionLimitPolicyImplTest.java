package ar.edu.utn.frc.tup.p4.executions.adapter.persistence;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class StudentExecutionLimitPolicyImplTest {

    private static final String STUDENT_ID = "student-1";
    private static final String ATTEMPT_ID = "attempt-1";
    private static final String SOURCE_SHA = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa";
    private static final UUID ORGANIZATION_ID = UUID.fromString("22222222-2222-4222-8222-222222222222");
    private static final int LIMIT = 3;

    private final SpringDataExecutionRepository springDataRepository = mock(SpringDataExecutionRepository.class);

    private final StudentExecutionLimitPolicyImpl policy =
            new StudentExecutionLimitPolicyImpl(springDataRepository, LIMIT);

    private void inFlight(final long count) {
        when(springDataRepository.countDistinctInFlightSubmissionsByOrganizationIdAndStudentId(
                eq(ORGANIZATION_ID), eq(STUDENT_ID))).thenReturn(count);
    }

    @Test
    void checkLimitReturnsDetailsWhenBelowLimit() {
        inFlight(2L);

        final var result = policy.checkLimit(STUDENT_ID, null, null, ORGANIZATION_ID);

        assertThat(result.isUnderLimit()).isTrue();
        assertThat(result.inFlight()).isEqualTo(2L);
        assertThat(result.limit()).isEqualTo(LIMIT);
    }

    @Test
    void checkLimitReturnsDetailsWhenAtLimit() {
        inFlight(3L);

        final var result = policy.checkLimit(STUDENT_ID, null, null, ORGANIZATION_ID);

        assertThat(result.isUnderLimit()).isFalse();
        assertThat(result.inFlight()).isEqualTo(3L);
        assertThat(result.limit()).isEqualTo(LIMIT);
    }

    @Test
    void checkLimitReturnsDetailsWhenAboveLimit() {
        inFlight(5L);

        final var result = policy.checkLimit(STUDENT_ID, null, null, ORGANIZATION_ID);

        assertThat(result.isUnderLimit()).isFalse();
        assertThat(result.inFlight()).isEqualTo(5L);
        assertThat(result.limit()).isEqualTo(LIMIT);
    }

    @Test
    void checkLimitReturnsDetailsWhenZeroInFlight() {
        inFlight(0L);

        final var result = policy.checkLimit(STUDENT_ID, null, null, ORGANIZATION_ID);

        assertThat(result.isUnderLimit()).isTrue();
        assertThat(result.inFlight()).isZero();
    }

    @Test
    void submissionAlreadyInFlightDoesNotConsumeQuotaEvenWhenAtLimit() {
        inFlight(LIMIT);
        when(springDataRepository.isSubmissionInFlightInOrganization(
                ORGANIZATION_ID, STUDENT_ID, ATTEMPT_ID, SOURCE_SHA)).thenReturn(true);

        final var result = policy.checkLimit(STUDENT_ID, ATTEMPT_ID, SOURCE_SHA, ORGANIZATION_ID);

        assertThat(result.isUnderLimit()).isTrue();
        assertThat(result.inFlight()).isEqualTo(3L);
    }

    @Test
    void newSubmissionAtLimitIsRejected() {
        inFlight(LIMIT);

        final var result = policy.checkLimit(STUDENT_ID, ATTEMPT_ID, SOURCE_SHA, ORGANIZATION_ID);

        assertThat(result.isUnderLimit()).isFalse();
        assertThat(result.inFlight()).isEqualTo(3L);
    }

    @Test
    void nullAttemptOrShaSkipsInFlightCheck() {
        inFlight(1L);

        final var result = policy.checkLimit(STUDENT_ID, null, SOURCE_SHA, ORGANIZATION_ID);

        assertThat(result.isUnderLimit()).isTrue();
        verify(springDataRepository, never()).isSubmissionInFlightInOrganization(any(), any(), any(), any());
    }

    @Test
    void returnsConfiguredRetryAfterSeconds() {
        final StudentExecutionLimitPolicyImpl customPolicy =
                new StudentExecutionLimitPolicyImpl(springDataRepository, 3, 45L);

        assertThat(customPolicy.getRetryAfterSeconds()).isEqualTo(45L);
    }

    @Test
    void defaultConstructorSetsDefaultRetryAfterSecondsToSixty() {
        assertThat(policy.getRetryAfterSeconds()).isEqualTo(60L);
    }

    @Test
    void constructorRejectsNonPositiveLimit() {
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                () -> new StudentExecutionLimitPolicyImpl(springDataRepository, 0, 60L));
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                () -> new StudentExecutionLimitPolicyImpl(springDataRepository, -1, 60L));
    }

    @Test
    void constructorRejectsNonPositiveRetryAfter() {
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                () -> new StudentExecutionLimitPolicyImpl(springDataRepository, 3, 0L));
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                () -> new StudentExecutionLimitPolicyImpl(springDataRepository, 3, -10L));
    }

    @Test
    void locksCountsAndChecksOnlyInsideTheOrganization() {
        inFlight(0L);

        policy.checkLimit(STUDENT_ID, ATTEMPT_ID, SOURCE_SHA, ORGANIZATION_ID);

        final InOrder inOrder = inOrder(springDataRepository);
        inOrder.verify(springDataRepository).acquireOrganizationStudentExecutionLock(ORGANIZATION_ID, STUDENT_ID);
        inOrder.verify(springDataRepository)
                .countDistinctInFlightSubmissionsByOrganizationIdAndStudentId(ORGANIZATION_ID, STUDENT_ID);
        inOrder.verify(springDataRepository)
                .isSubmissionInFlightInOrganization(ORGANIZATION_ID, STUDENT_ID, ATTEMPT_ID, SOURCE_SHA);
    }
}
