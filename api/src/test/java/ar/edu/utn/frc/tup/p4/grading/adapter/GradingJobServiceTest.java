package ar.edu.utn.frc.tup.p4.grading.adapter;

import ar.edu.utn.frc.tup.p4.grading.adapter.persistence.GradingJobRepository;
import ar.edu.utn.frc.tup.p4.executions.domain.ExecutionStatus;
import ar.edu.utn.frc.tup.p4.grading.domain.StaleClaimException;
import ar.edu.utn.frc.tup.p4.executions.domain.port.ExecutionCloser;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Acceptance of HU-2.1-T3 (CA3): the guard is the UPDATE itself, so this
 * test pins the contract of {@link GradingJobRepository#acceptResult} — one
 * row means the claim still owns the job, zero rows mean the caller must
 * reject the result. The statement runs on PostgreSQL only (CAST AS jsonb),
 * its race behaviour is covered by the integration test against PG.
 */
class GradingJobServiceTest {

    private static final String RESULT = "{\"status\":\"COMPLETED\"}";
    private static final String UNKNOWN_STATUS_RESULT = "{\"status\":\"unknown\"}";
    private static final BigDecimal EARNED = new BigDecimal("85");
    private static final BigDecimal MAX = new BigDecimal("100");

    private static final Instant NOW = Instant.parse("2026-10-19T12:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);

    private final GradingJobRepository repository = mock(GradingJobRepository.class);
    private final ExecutionCloser closer = mock(ExecutionCloser.class);
    private final GradingJobService service = new GradingJobService(repository, closer, CLOCK);

    @Test
    @DisplayName("Escenario 3 (CA3): an UPDATE that matched no row rejects the result")
    void staleClaimIsRejected() {
        when(repository.acceptResult(eq(7L), eq("run-2"), eq(RESULT), eq(EARNED), eq(MAX),
                any(Instant.class))).thenReturn(0);

        assertThrows(StaleClaimException.class,
                () -> service.acceptResult(7L, "run-2", RESULT, EARNED, MAX));
        verify(closer, never()).closeByJob(eq(7L), any(ExecutionStatus.class));
    }

    @Test
    @DisplayName("Escenario 3 (CA3): the run that still owns the job wins the acceptance")
    void winningClaimIsAccepted() {
        when(repository.acceptResult(eq(7L), eq("run-1"), eq(RESULT), eq(EARNED), eq(MAX),
                any(Instant.class))).thenReturn(1);

        assertDoesNotThrow(() -> service.acceptResult(7L, "run-1", RESULT, EARNED, MAX));
        verify(repository).acceptResult(
                eq(7L), eq("run-1"), eq(RESULT), eq(EARNED), eq(MAX), any(Instant.class));
        verify(closer).closeByJob(7L, ExecutionStatus.COMPLETED);
    }

    @Test
    @DisplayName("An unknown agent status is accepted but closes the execution as INTERNAL_ERROR")
    void unknownStatusClosesWithInternalError() {
        when(repository.acceptResult(eq(7L), eq("run-1"), eq(UNKNOWN_STATUS_RESULT), eq(EARNED), eq(MAX),
                any(Instant.class))).thenReturn(1);

        assertDoesNotThrow(() -> service.acceptResult(7L, "run-1", UNKNOWN_STATUS_RESULT, EARNED, MAX));
        verify(repository).acceptResult(
                eq(7L), eq("run-1"), eq(UNKNOWN_STATUS_RESULT), eq(EARNED), eq(MAX), any(Instant.class));
        verify(closer).closeByJob(7L, ExecutionStatus.INTERNAL_ERROR);
    }

    @Test
    @DisplayName("The acceptance timestamp comes from the injected clock")
    void acceptanceUsesTheInjectedClock() {
        when(repository.acceptResult(eq(7L), eq("run-1"), eq(RESULT), eq(EARNED), eq(MAX),
                eq(NOW))).thenReturn(1);

        assertDoesNotThrow(() -> service.acceptResult(7L, "run-1", RESULT, EARNED, MAX));
        verify(repository).acceptResult(7L, "run-1", RESULT, EARNED, MAX, NOW);
    }
}
