package ar.edu.utn.frc.tup.p4.executions.domain;

import ar.edu.utn.frc.tup.p4.TestOrganizationIds;

import ar.edu.utn.frc.tup.p4.executions.domain.port.ChallengeDryRunStorage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

/**
 * Unit tests for {@link DryRunLimitPolicy} (HU-9.4-T1).
 */
class DryRunLimitPolicyTest {

    private static final String REPO = "utn-frc/sandbox-challenges";
    private static final String PATH = "tp1/grading.yml";
    private static final ChallengeRef CHALLENGE = new ChallengeRef(REPO, PATH);
    private static final UUID ORGANIZATION_ID = TestOrganizationIds.ORGANIZATION_ID;

    private static final Instant NOW = Instant.parse("2026-10-17T12:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);

    private static final Duration WINDOW = Duration.ofHours(1);
    private static final Duration IN_FLIGHT_RETRY = Duration.ofSeconds(30);
    private static final int MAX_PER_WINDOW = 10;
    private static final int MAX_IN_FLIGHT = 1;

    private static final DryRunLimitConfig CONFIG = new DryRunLimitConfig(
            MAX_PER_WINDOW, WINDOW, MAX_IN_FLIGHT, IN_FLIGHT_RETRY);

    private ChallengeDryRunStorage storage;
    private DryRunLimitPolicy policy;

    @BeforeEach
    void setUp() {
        storage = mock(ChallengeDryRunStorage.class);
        policy = new DryRunLimitPolicy(storage, CONFIG, CLOCK);
    }

    @Test
    @DisplayName("Acquires lock before querying storage")
    void acquiresLockBeforeQueryingStorage() {
        when(storage.countInFlight(eq(CHALLENGE), eq(ORGANIZATION_ID))).thenReturn(0L);
        when(storage.countInWindow(eq(CHALLENGE), any(), eq(ORGANIZATION_ID))).thenReturn(0L);

        final DryRunLimitDecision decision = policy.evaluate(CHALLENGE, TestOrganizationIds.ORGANIZATION_ID);

        assertThat(decision.allowed()).isTrue();
        final InOrder inOrder = inOrder(storage);
        inOrder.verify(storage).acquireChallengeLock(CHALLENGE, ORGANIZATION_ID);
        inOrder.verify(storage).countInFlight(CHALLENGE, ORGANIZATION_ID);
        inOrder.verify(storage).countInWindow(eq(CHALLENGE), eq(NOW.minus(WINDOW)), eq(ORGANIZATION_ID));
    }

    @Test
    @DisplayName("Allows dry-run when zero jobs exist (average case)")
    void allowsDryRunWhenZeroJobsExist() {
        when(storage.countInFlight(eq(CHALLENGE), eq(ORGANIZATION_ID))).thenReturn(0L);
        when(storage.countInWindow(eq(CHALLENGE), any(), eq(ORGANIZATION_ID))).thenReturn(0L);

        final DryRunLimitDecision decision = policy.evaluate(CHALLENGE, TestOrganizationIds.ORGANIZATION_ID);

        assertThat(decision.allowed()).isTrue();
        assertThat(decision.rejectionCode()).isNull();
        assertThat(decision.retryAfter()).isNull();
    }

    @Test
    @DisplayName("Rejects with DRY_RUN_IN_PROGRESS when in-flight limit is reached")
    void rejectsWhenInFlightLimitReached() {
        when(storage.countInFlight(eq(CHALLENGE), eq(ORGANIZATION_ID))).thenReturn(1L);

        final DryRunLimitDecision decision = policy.evaluate(CHALLENGE, TestOrganizationIds.ORGANIZATION_ID);

        assertThat(decision.allowed()).isFalse();
        assertThat(decision.rejectionCode()).isEqualTo(DryRunRejectionCode.DRY_RUN_IN_PROGRESS);
        assertThat(decision.retryAfter()).isEqualTo(NOW.plus(IN_FLIGHT_RETRY));
        verify(storage).acquireChallengeLock(CHALLENGE, ORGANIZATION_ID);
        verify(storage).countInFlight(CHALLENGE, ORGANIZATION_ID);
        verifyNoMoreInteractions(storage);
    }

    @Test
    @DisplayName("Allows 10th dry-run when count in window is 9 (border case)")
    void allowsTenthDryRunWhenCountInWindowIsNine() {
        when(storage.countInFlight(eq(CHALLENGE), eq(ORGANIZATION_ID))).thenReturn(0L);
        when(storage.countInWindow(eq(CHALLENGE), eq(NOW.minus(WINDOW)), eq(ORGANIZATION_ID))).thenReturn(9L);

        final DryRunLimitDecision decision = policy.evaluate(CHALLENGE, TestOrganizationIds.ORGANIZATION_ID);

        assertThat(decision.allowed()).isTrue();
    }

    @Test
    @DisplayName("Rejects with DRY_RUN_RATE_LIMITED when count in window is 10 (border case)")
    void rejectsEleventhDryRunWhenCountInWindowIsTen() {
        final Instant oldestJobCreatedAt = NOW.minus(Duration.ofMinutes(45));
        when(storage.countInFlight(eq(CHALLENGE), eq(ORGANIZATION_ID))).thenReturn(0L);
        when(storage.countInWindow(eq(CHALLENGE), eq(NOW.minus(WINDOW)), eq(ORGANIZATION_ID))).thenReturn(10L);
        when(storage.findOldestInWindow(eq(CHALLENGE), eq(NOW.minus(WINDOW)), eq(ORGANIZATION_ID)))
                .thenReturn(Optional.of(oldestJobCreatedAt));

        final DryRunLimitDecision decision = policy.evaluate(CHALLENGE, TestOrganizationIds.ORGANIZATION_ID);

        assertThat(decision.allowed()).isFalse();
        assertThat(decision.rejectionCode()).isEqualTo(DryRunRejectionCode.DRY_RUN_RATE_LIMITED);
        assertThat(decision.retryAfter()).isEqualTo(oldestJobCreatedAt.plus(WINDOW));
    }

    @Test
    @DisplayName("Adjusts retryAfter to now plus 1s if oldest job plus window is in the past")
    void adjustsRetryAfterIfOldestPlusWindowIsPast() {
        final Instant oldestJobCreatedAt = NOW.minus(Duration.ofHours(1));
        when(storage.countInFlight(eq(CHALLENGE), eq(ORGANIZATION_ID))).thenReturn(0L);
        when(storage.countInWindow(eq(CHALLENGE), eq(NOW.minus(WINDOW)), eq(ORGANIZATION_ID))).thenReturn(10L);
        when(storage.findOldestInWindow(eq(CHALLENGE), eq(NOW.minus(WINDOW)), eq(ORGANIZATION_ID)))
                .thenReturn(Optional.of(oldestJobCreatedAt));

        final DryRunLimitDecision decision = policy.evaluate(CHALLENGE, TestOrganizationIds.ORGANIZATION_ID);

        assertThat(decision.allowed()).isFalse();
        assertThat(decision.rejectionCode()).isEqualTo(DryRunRejectionCode.DRY_RUN_RATE_LIMITED);
        assertThat(decision.retryAfter()).isEqualTo(NOW.plusSeconds(1));
    }

    @Test
    @DisplayName("Validates null arguments in constructor and evaluate")
    void validatesNullArguments() {
        assertThatThrownBy(() -> new DryRunLimitPolicy(null, CONFIG, CLOCK))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new DryRunLimitPolicy(storage, null, CLOCK))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new DryRunLimitPolicy(storage, CONFIG, null))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> policy.evaluate(null, TestOrganizationIds.ORGANIZATION_ID))
                .isInstanceOf(NullPointerException.class);
    }
}
