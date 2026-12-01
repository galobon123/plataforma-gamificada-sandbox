package ar.edu.utn.frc.tup.p4.executions.adapter.persistence;

import ar.edu.utn.frc.tup.p4.executions.domain.ExecutionStatus;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class DefaultQueueDepthPolicyTest {

    @Mock
    private SpringDataExecutionRepository repository;

    private static final String QUEUED = ExecutionStatus.QUEUED.name();

    @Test
    @DisplayName("permite ejecución cuando el conteo en QUEUED es menor al límite")
    void allowsExecutionWhenQueuedCountIsBelowLimit() {
        when(repository.countByStatus(QUEUED)).thenReturn(4L);

        final DefaultQueueDepthPolicy policy = new DefaultQueueDepthPolicy(repository, 5, 30);

        assertTrue(policy.isUnderLimit());
        assertEquals(30, policy.getRetryAfterSeconds());
    }

    @Test
    @DisplayName("rechaza ejecución cuando el conteo en QUEUED alcanza el límite")
    void rejectsExecutionWhenQueuedCountReachesLimit() {
        when(repository.countByStatus(QUEUED)).thenReturn(5L);

        final DefaultQueueDepthPolicy policy = new DefaultQueueDepthPolicy(repository, 5, 30);

        assertFalse(policy.isUnderLimit());
        assertEquals(30, policy.getRetryAfterSeconds());
    }

    @Test
    @DisplayName("rechaza ejecución cuando el conteo en QUEUED supera el límite")
    void rejectsExecutionWhenQueuedCountExceedsLimit() {
        when(repository.countByStatus(QUEUED)).thenReturn(6L);

        final DefaultQueueDepthPolicy policy = new DefaultQueueDepthPolicy(repository, 5, 45);

        assertFalse(policy.isUnderLimit());
        assertEquals(45, policy.getRetryAfterSeconds());
    }

    @Test
    @DisplayName("rechaza parámetros inválidos en el constructor")
    void rejectsInvalidConstructorParameters() {
        assertThrows(IllegalArgumentException.class, () -> new DefaultQueueDepthPolicy(repository, 0, 10));
        assertThrows(IllegalArgumentException.class, () -> new DefaultQueueDepthPolicy(repository, -1, 10));
        assertThrows(IllegalArgumentException.class, () -> new DefaultQueueDepthPolicy(repository, 10, 0));
        assertThrows(IllegalArgumentException.class, () -> new DefaultQueueDepthPolicy(repository, 10, -5));
    }
}
