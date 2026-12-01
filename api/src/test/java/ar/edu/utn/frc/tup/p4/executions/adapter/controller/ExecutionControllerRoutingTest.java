package ar.edu.utn.frc.tup.p4.executions.adapter.controller;

import ar.edu.utn.frc.tup.p4.shared.errors.ApiException;
import ar.edu.utn.frc.tup.p4.shared.errors.ErrorCode;
import ar.edu.utn.frc.tup.p4.executions.adapter.ExecutionApplicationService;
import ar.edu.utn.frc.tup.p4.executions.adapter.controller.CreateExecutionRequest.SourceRequest;
import ar.edu.utn.frc.tup.p4.executions.adapter.controller.CreateExecutionRequest.TestsRequest;
import ar.edu.utn.frc.tup.p4.executions.domain.ExecutionAccepted;
import ar.edu.utn.frc.tup.p4.executions.domain.ExecutionStatus;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Unit tests for routing and idempotency validation in {@link ExecutionController}.
 */
@ExtendWith(MockitoExtension.class)
@SuppressWarnings("PMD.AvoidDuplicateLiterals")
class ExecutionControllerRoutingTest {

    private static final String SHA = "3f9a1c2e4b5d6f708192a3b4c5d6e7f809102132";

    @Mock
    private ListExecutionsQuery listExecutionsQuery;

    @Mock
    private GetExecutionQuery getExecutionQuery;

    @Mock
    private ExecutionApplicationService applicationService;

    private ExecutionRejectionMapper rejectionMapper;

    private ExecutionController controller;

    @BeforeEach
    void setUp() {
        this.rejectionMapper = new ExecutionRejectionMapper();
        this.controller = new ExecutionController(getExecutionQuery, applicationService, rejectionMapper, listExecutionsQuery);
    }

    @Test
    void delegatesToAcceptSourceWhenTheIdempotencyKeyIsPresent() {
        final String idempotencyKey = "key-123";
        final String executionId = UUID.randomUUID().toString();
        final CreateExecutionRequest request = sourceRequest();

        when(applicationService.acceptSource(eq(request), eq(idempotencyKey)))
                .thenReturn(new ExecutionAccepted(executionId, ExecutionStatus.QUEUED));

        final ExecutionAcceptedResponse response = controller.create(request, idempotencyKey);

        assertNotNull(response);
        assertEquals(executionId, response.executionId());
        assertEquals(ExecutionStatus.QUEUED.name(), response.status());

        verify(applicationService).acceptSource(eq(request), eq(idempotencyKey));
    }

    @Test
    void rejectsWithMissingIdempotencyKeyWhenTheHeaderIsNull() {
        final ApiException exception = assertThrows(ApiException.class,
                () -> controller.create(sourceRequest(), null));

        assertEquals(HttpStatus.UNPROCESSABLE_ENTITY, exception.getStatus());
        assertEquals(ErrorCode.SANDBOX_MISSING_IDEMPOTENCY_KEY, exception.getCode());

        verify(applicationService, never()).acceptSource(any(CreateExecutionRequest.class), any());
    }

    @Test
    void rejectsWithMissingIdempotencyKeyWhenTheHeaderIsBlank() {
        final ApiException exception = assertThrows(ApiException.class,
                () -> controller.create(sourceRequest(), "   "));

        assertEquals(HttpStatus.UNPROCESSABLE_ENTITY, exception.getStatus());
        assertEquals(ErrorCode.SANDBOX_MISSING_IDEMPOTENCY_KEY, exception.getCode());

        verify(applicationService, never()).acceptSource(any(CreateExecutionRequest.class), any());
    }

    private CreateExecutionRequest sourceRequest() {
        return new CreateExecutionRequest(
                "java21-junit",
                "student-1",
                "course-1",
                "att-1",
                new SourceRequest("tpi-org/student-1", SHA),
                new TestsRequest("tpi-org/private-tests", SHA, "challenges/ej1"),
                null);
    }
}
