package ar.edu.utn.frc.tup.p4.grading.adapter.persistence;

import ar.edu.utn.frc.tup.p4.executions.domain.FailureCause;
import ar.edu.utn.frc.tup.p4.executions.domain.RegradeOutcome;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class GradingJobRegraderAdapterTest {

    private static final UUID EXECUTION_ID = UUID.fromString("11111111-1111-1111-1111-111111111111");

    @Mock
    private GradingJobRepository repository;

    private GradingJobRegraderAdapter adapter;

    @BeforeEach
    void setUp() {
        adapter = new GradingJobRegraderAdapter(repository);
    }

    @Test
    @DisplayName("Constructor rejects null repository")
    void constructorRejectsNull() {
        assertThatThrownBy(() -> new GradingJobRegraderAdapter(null))
                .isInstanceOf(NullPointerException.class);
    }

    @Test
    @DisplayName("regrade rejects null executionId")
    void regradeRejectsNull() {
        assertThatThrownBy(() -> adapter.regrade(null))
                .isInstanceOf(NullPointerException.class);
    }

    @Test
    @DisplayName("invalid_grading_config returns NOT_REGRADABLE_NON_RETRYABLE")
    void invalidGradingConfigIsNonRetryable() {
        when(repository.regradeInternalError(EXECUTION_ID)).thenReturn(0);
        when(repository.existsByExecutionIdAndDryRunFalse(EXECUTION_ID)).thenReturn(true);
        when(repository.findFailureCauseByExecutionId(EXECUTION_ID))
                .thenReturn(Optional.of(FailureCause.INVALID_GRADING_CONFIG.wireValue()));

        final RegradeOutcome outcome = adapter.regrade(EXECUTION_ID);

        assertThat(outcome).isEqualTo(RegradeOutcome.NOT_REGRADABLE_NON_RETRYABLE);
    }

    @Test
    @DisplayName("download_rejected returns NOT_REGRADABLE_NON_RETRYABLE")
    void downloadRejectedIsNonRetryable() {
        when(repository.regradeInternalError(EXECUTION_ID)).thenReturn(0);
        when(repository.existsByExecutionIdAndDryRunFalse(EXECUTION_ID)).thenReturn(true);
        when(repository.findFailureCauseByExecutionId(EXECUTION_ID))
                .thenReturn(Optional.of(FailureCause.DOWNLOAD_REJECTED.wireValue()));

        final RegradeOutcome outcome = adapter.regrade(EXECUTION_ID);

        assertThat(outcome).isEqualTo(RegradeOutcome.NOT_REGRADABLE_NON_RETRYABLE);
    }

    @Test
    @DisplayName("retryable failure cause allows regrade and returns REGRADED on successful update")
    void retryableCauseAllowsRegrade() {
        when(repository.regradeInternalError(EXECUTION_ID)).thenReturn(1);

        final RegradeOutcome outcome = adapter.regrade(EXECUTION_ID);

        assertThat(outcome).isEqualTo(RegradeOutcome.REGRADED);
        verify(repository).regradeInternalError(EXECUTION_ID);
    }

    @Test
    @DisplayName("update 0 when execution exists with retryable cause returns NOT_REGRADABLE")
    void updateZeroWhenExistsReturnsNotRegradable() {
        when(repository.regradeInternalError(EXECUTION_ID)).thenReturn(0);
        when(repository.existsByExecutionIdAndDryRunFalse(EXECUTION_ID)).thenReturn(true);
        when(repository.findFailureCauseByExecutionId(EXECUTION_ID))
                .thenReturn(Optional.of(FailureCause.DOWNLOAD_FAILED.wireValue()));

        final RegradeOutcome outcome = adapter.regrade(EXECUTION_ID);

        assertThat(outcome).isEqualTo(RegradeOutcome.NOT_REGRADABLE);
    }

    @Test
    @DisplayName("update 0 when execution exists with empty cause returns NOT_REGRADABLE")
    void updateZeroWhenExistsWithEmptyCauseReturnsNotRegradable() {
        when(repository.regradeInternalError(EXECUTION_ID)).thenReturn(0);
        when(repository.existsByExecutionIdAndDryRunFalse(EXECUTION_ID)).thenReturn(true);
        when(repository.findFailureCauseByExecutionId(EXECUTION_ID)).thenReturn(Optional.empty());

        final RegradeOutcome outcome = adapter.regrade(EXECUTION_ID);

        assertThat(outcome).isEqualTo(RegradeOutcome.NOT_REGRADABLE);
    }

    @Test
    @DisplayName("update 0 when execution does not exist returns NOT_FOUND")
    void updateZeroWhenNotExistsReturnsNotFound() {
        when(repository.regradeInternalError(EXECUTION_ID)).thenReturn(0);
        when(repository.existsByExecutionIdAndDryRunFalse(EXECUTION_ID)).thenReturn(false);

        final RegradeOutcome outcome = adapter.regrade(EXECUTION_ID);

        assertThat(outcome).isEqualTo(RegradeOutcome.NOT_FOUND);
    }
}
