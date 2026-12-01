package ar.edu.utn.frc.tup.p4.executions.adapter;

import ar.edu.utn.frc.tup.p4.TestOrganizationIds;
import ar.edu.utn.frc.tup.p4.authz.ActiveOrganizationGuard;
import ar.edu.utn.frc.tup.p4.authz.OrganizationContext;
import ar.edu.utn.frc.tup.p4.authz.ResourceNotFoundException;

import ar.edu.utn.frc.tup.p4.executions.adapter.controller.ExecutionRejectionMapper;
import ar.edu.utn.frc.tup.p4.executions.domain.Execution;
import ar.edu.utn.frc.tup.p4.executions.domain.ExecutionAccepted;
import ar.edu.utn.frc.tup.p4.executions.domain.ExecutionIdentity;
import ar.edu.utn.frc.tup.p4.executions.domain.ExecutionSnapshot;
import ar.edu.utn.frc.tup.p4.executions.domain.ExecutionStatus;
import ar.edu.utn.frc.tup.p4.executions.domain.RegradeOutcome;
import ar.edu.utn.frc.tup.p4.executions.domain.port.ExecutionRegrader;
import ar.edu.utn.frc.tup.p4.executions.domain.port.ExecutionRepository;
import ar.edu.utn.frc.tup.p4.executions.domain.port.QueueDepthPolicy;
import ar.edu.utn.frc.tup.p4.executions.domain.port.RegradeRegistry;
import ar.edu.utn.frc.tup.p4.shared.errors.ApiException;
import ar.edu.utn.frc.tup.p4.shared.errors.ErrorCode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;

import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Issue #555: the order of the checks of the explicit re-run of an INTERNAL_ERROR execution.
 */
@ExtendWith(MockitoExtension.class)
class ExecutionRegradeServiceTest {

    private static final UUID EXECUTION = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final String KEY = "regrade-key";
    private static final String TEACHER = "teacher-1";

    @Mock
    private ExecutionRegrader regrader;

    @Mock
    private RegradeRegistry registry;

    @Mock
    private ExecutionRepository executions;

    @Mock
    private QueueDepthPolicy queueDepth;

    @Mock
    private OrganizationContext organizationContext;

    @Mock
    private ActiveOrganizationGuard activeOrganizationGuard;

    private ExecutionRegradeService service;

    @BeforeEach
    void setUp() {
        service = new ExecutionRegradeService(regrader, registry, executions, queueDepth,
                new ExecutionRejectionMapper(), organizationContext, activeOrganizationGuard);
    }

    @Test
    @DisplayName("a regradable execution is re-run once, the key is recorded and the answer is QUEUED")
    void regradesAndRecordsTheKey() {
        when(registry.executionOf(KEY)).thenReturn(Optional.empty());
        when(queueDepth.isUnderLimit()).thenReturn(true);
        when(regrader.regrade(EXECUTION)).thenReturn(RegradeOutcome.REGRADED);

        final ExecutionAccepted accepted = service.regrade(EXECUTION.toString(), KEY, TEACHER);

        assertThat(accepted).isEqualTo(new ExecutionAccepted(EXECUTION.toString(), ExecutionStatus.QUEUED));
        final InOrder order = inOrder(registry, queueDepth, regrader);
        order.verify(registry).lock(KEY);
        order.verify(registry).executionOf(KEY);
        order.verify(queueDepth).isUnderLimit();
        order.verify(regrader).regrade(EXECUTION);
        order.verify(registry).record(KEY, EXECUTION, TEACHER);
    }

    @Test
    @DisplayName("an inactive organization is refused (404) before anything is re-queued")
    void inactiveOrganizationIsNotRequeued() {
        when(registry.executionOf(KEY)).thenReturn(Optional.empty());
        when(organizationContext.currentOrganizationId()).thenReturn(TestOrganizationIds.ORGANIZATION_ID);
        doThrow(new ResourceNotFoundException()).when(activeOrganizationGuard)
                .requireActive(TestOrganizationIds.ORGANIZATION_ID);

        assertThatThrownBy(() -> service.regrade(EXECUTION.toString(), KEY, TEACHER))
                .isInstanceOf(ResourceNotFoundException.class);
        verifyNoInteractions(regrader);
        verify(registry, never()).record(KEY, EXECUTION, TEACHER);
    }

    @Test
    @DisplayName("the same key on the same execution replays the current state before any limit or re-run")
    void replaysTheSameKey() {
        when(registry.executionOf(KEY)).thenReturn(Optional.of(EXECUTION));
        when(executions.findById(EXECUTION.toString())).thenReturn(Optional.of(execution(ExecutionStatus.RUNNING)));

        final ExecutionAccepted accepted = service.regrade(EXECUTION.toString(), KEY, TEACHER);

        assertThat(accepted).isEqualTo(new ExecutionAccepted(EXECUTION.toString(), ExecutionStatus.RUNNING));
        verifyNoInteractions(regrader, queueDepth);
        verify(registry, never()).record(KEY, EXECUTION, TEACHER);
    }

    @Test
    @DisplayName("the same key on another execution is an idempotency conflict (409)")
    void sameKeyOnAnotherExecutionConflicts() {
        when(registry.executionOf(KEY)).thenReturn(Optional.of(UUID.randomUUID()));

        assertThatThrownBy(() -> service.regrade(EXECUTION.toString(), KEY, TEACHER))
                .isInstanceOfSatisfying(ApiException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(ex.getCode()).isEqualTo(ErrorCode.SANDBOX_IDEMPOTENCY_CONFLICT);
                });
        verifyNoInteractions(regrader, queueDepth);
    }

    @Test
    @DisplayName("a full global queue is a 429 with Retry-After and nothing is re-run")
    void fullQueueIsRejected() {
        when(registry.executionOf(KEY)).thenReturn(Optional.empty());
        when(queueDepth.isUnderLimit()).thenReturn(false);
        when(queueDepth.getRetryAfterSeconds()).thenReturn(30L);

        assertThatThrownBy(() -> service.regrade(EXECUTION.toString(), KEY, TEACHER))
                .isInstanceOfSatisfying(ApiException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
                    assertThat(ex.getCode()).isEqualTo(ErrorCode.SANDBOX_QUEUE_FULL);
                    assertThat(ex.getRetryAfterSeconds()).isEqualTo(30L);
                });
        verifyNoInteractions(regrader);
        verify(registry, never()).record(KEY, EXECUTION, TEACHER);
    }

    @Test
    @DisplayName("an execution that is not INTERNAL_ERROR is a 409 SANDBOX_EXECUTION_NOT_REGRADABLE")
    void notRegradableIsAConflict() {
        when(registry.executionOf(KEY)).thenReturn(Optional.empty());
        when(queueDepth.isUnderLimit()).thenReturn(true);
        when(regrader.regrade(EXECUTION)).thenReturn(RegradeOutcome.NOT_REGRADABLE);

        assertThatThrownBy(() -> service.regrade(EXECUTION.toString(), KEY, TEACHER))
                .isInstanceOfSatisfying(ApiException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(ex.getCode()).isEqualTo(ErrorCode.SANDBOX_EXECUTION_NOT_REGRADABLE);
                });
        verify(registry, never()).record(KEY, EXECUTION, TEACHER);
    }

    @Test
    @DisplayName("an execution failed due to non-retryable config is a 409 SANDBOX_EXECUTION_NOT_REGRADABLE with detail")
    void notRegradableNonRetryableIsAConflictWithDetail() {
        when(registry.executionOf(KEY)).thenReturn(Optional.empty());
        when(queueDepth.isUnderLimit()).thenReturn(true);
        when(regrader.regrade(EXECUTION)).thenReturn(RegradeOutcome.NOT_REGRADABLE_NON_RETRYABLE);

        assertThatThrownBy(() -> service.regrade(EXECUTION.toString(), KEY, TEACHER))
                .isInstanceOfSatisfying(ApiException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(ex.getCode()).isEqualTo(ErrorCode.SANDBOX_EXECUTION_NOT_REGRADABLE);
                    assertThat(ex.getMessage()).isEqualTo(
                            "The grading configuration is invalid and cannot be regraded; fix the configuration and resubmit.");
                });
        verify(registry, never()).record(KEY, EXECUTION, TEACHER);
    }

    @Test
    @DisplayName("an unknown execution is a 404")
    void unknownExecutionIsNotFound() {
        when(registry.executionOf(KEY)).thenReturn(Optional.empty());
        when(queueDepth.isUnderLimit()).thenReturn(true);
        when(regrader.regrade(EXECUTION)).thenReturn(RegradeOutcome.NOT_FOUND);

        assertThatThrownBy(() -> service.regrade(EXECUTION.toString(), KEY, TEACHER))
                .isInstanceOfSatisfying(ApiException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.NOT_FOUND);
                    assertThat(ex.getCode()).isEqualTo(ErrorCode.SANDBOX_EXECUTION_NOT_FOUND);
                });
    }

    @Test
    @DisplayName("a malformed id is a 404 before anything is touched")
    void malformedIdIsNotFound() {
        assertThatThrownBy(() -> service.regrade("not-a-uuid", KEY, TEACHER))
                .isInstanceOfSatisfying(ApiException.class,
                        ex -> assertThat(ex.getStatus()).isEqualTo(HttpStatus.NOT_FOUND));
        verifyNoInteractions(registry, regrader, queueDepth);
    }

    private static Execution execution(final ExecutionStatus status) {
        return Execution.reconstitute(new ExecutionSnapshot(EXECUTION.toString(),
                new ExecutionIdentity(
                "k",
                "java21-junit",
                "student-1",
                "course-1",
                TestOrganizationIds.ORGANIZATION_ID,
                null,
                null
        ), "fp", status));
    }
}
