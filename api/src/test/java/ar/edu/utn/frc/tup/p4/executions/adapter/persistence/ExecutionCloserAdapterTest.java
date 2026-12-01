package ar.edu.utn.frc.tup.p4.executions.adapter.persistence;

import ar.edu.utn.frc.tup.p4.executions.domain.ExecutionStatus;
import org.junit.jupiter.api.Test;
import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

class ExecutionCloserAdapterTest {

    private static final long JOB_ID = 7L;

    private final JdbcTemplate jdbcTemplate = mock(JdbcTemplate.class);
    private final ExecutionCompletedOutboxPublisher publisher = mock(ExecutionCompletedOutboxPublisher.class);
    private final ExecutionCloserAdapter closer = new ExecutionCloserAdapter(jdbcTemplate, publisher);

    @Test
    void closesTheExecutionAndHandsTheOutcomeToTheOutboxPublisher() {
        when(jdbcTemplate.update(anyString(), eq("COMPLETED"), eq(JOB_ID))).thenReturn(1);

        assertThat(closer.closeByJob(JOB_ID, ExecutionStatus.COMPLETED)).isEqualTo(1);

        verify(publisher).publishIfClosed(JOB_ID, "COMPLETED", 1);
    }

    @Test
    void reportsZeroWhenTheExecutionWasAlreadyClosed() {
        when(jdbcTemplate.update(anyString(), eq("INTERNAL_ERROR"), eq(JOB_ID))).thenReturn(0);

        assertThat(closer.closeByJob(JOB_ID, ExecutionStatus.INTERNAL_ERROR)).isZero();

        verify(publisher).publishIfClosed(JOB_ID, "INTERNAL_ERROR", 0);
    }

    @Test
    void doesNothingForADryRunJob() {
        when(jdbcTemplate.queryForObject(anyString(), eq(Boolean.class), eq(JOB_ID))).thenReturn(true);

        assertThat(closer.closeByJob(JOB_ID, ExecutionStatus.COMPLETED)).isZero();

        verify(jdbcTemplate).queryForObject(anyString(), eq(Boolean.class), eq(JOB_ID));
        verifyNoMoreInteractions(jdbcTemplate);
        verifyNoInteractions(publisher);
    }

    @Test
    void keepsClosingARealJob() {
        when(jdbcTemplate.queryForObject(anyString(), eq(Boolean.class), eq(JOB_ID))).thenReturn(false);
        when(jdbcTemplate.update(anyString(), eq("COMPLETED"), eq(JOB_ID))).thenReturn(1);

        assertThat(closer.closeByJob(JOB_ID, ExecutionStatus.COMPLETED)).isEqualTo(1);

        verify(publisher).publishIfClosed(JOB_ID, "COMPLETED", 1);
    }

    @Test
    void keepsClosingWhenTheJobDoesNotExist() {
        when(jdbcTemplate.queryForObject(anyString(), eq(Boolean.class), eq(JOB_ID)))
                .thenThrow(new EmptyResultDataAccessException(1));
        when(jdbcTemplate.update(anyString(), eq("COMPLETED"), eq(JOB_ID))).thenReturn(0);

        assertThat(closer.closeByJob(JOB_ID, ExecutionStatus.COMPLETED)).isZero();

        verify(publisher).publishIfClosed(JOB_ID, "COMPLETED", 0);
    }
}
