package ar.edu.utn.frc.tup.p4.executions.adapter.controller;

import ar.edu.utn.frc.tup.p4.TestOrganizationIds;

import ar.edu.utn.frc.tup.p4.shared.errors.ApiException;
import ar.edu.utn.frc.tup.p4.shared.errors.ErrorCode;
import ar.edu.utn.frc.tup.p4.executions.adapter.persistence.ExecutionEntity;
import ar.edu.utn.frc.tup.p4.executions.adapter.persistence.SpringDataExecutionRepository;
import ar.edu.utn.frc.tup.p4.executions.domain.Execution;
import ar.edu.utn.frc.tup.p4.executions.domain.ExecutionStatus;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;


import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
@ActiveProfiles("test")
class GetExecutionQueryTest {

    @Autowired
    private GetExecutionQuery getExecutionQuery;

    @Autowired
    private SpringDataExecutionRepository springDataRepository;

    @BeforeEach
    void bindOrganizationRequest() {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/sandbox/executions");
        request.addHeader("X-Principal-Type", "service");
        request.addHeader("X-Organization-Id", TestOrganizationIds.ORGANIZATION_ID.toString());
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
    }

    @AfterEach
    void clearRequestContext() {
        RequestContextHolder.resetRequestAttributes();
    }

    @Test
    void omitsResultWhileQueued() {
        final ExecutionEntity entity = save(newExecution("submission-a:1"), ExecutionStatus.QUEUED, null, null, null);

        final ExecutionResponse response = getExecutionQuery.byId(entity.getId().toString());

        assertThat(response.status()).isEqualTo("QUEUED");
        assertThat(response.result()).isNull();
    }

    @Test
    void includesRawResultWhenTerminal() {
        final ExecutionEntity entity =
                save(newExecution("submission-b:1"), ExecutionStatus.COMPLETED, "ok", "", 0);

        final ExecutionResponse response = getExecutionQuery.byId(entity.getId().toString());

        assertThat(response.status()).isEqualTo("COMPLETED");
        assertThat(response.result()).isNotNull();
        assertThat(response.result().stdout()).isEqualTo("ok");
        assertThat(response.result().exitCode()).isZero();
    }

    @Test
    void rejectsAnUnknownIdWithExecutionNotFound() {
        final String randomId = java.util.UUID.randomUUID().toString();

        assertThatThrownBy(() -> getExecutionQuery.byId(randomId))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> {
                    final ApiException apiException = (ApiException) ex;
                    assertThat(apiException.getStatus()).isEqualTo(HttpStatus.NOT_FOUND);
                    assertThat(apiException.getCode()).isEqualTo(ErrorCode.SANDBOX_EXECUTION_NOT_FOUND);
                });
    }

    @Test
    void rejectsAMalformedIdWithExecutionNotFound() {
        assertThatThrownBy(() -> getExecutionQuery.byId("not-a-uuid"))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> assertThat(((ApiException) ex).getCode()).isEqualTo(ErrorCode.SANDBOX_EXECUTION_NOT_FOUND));
    }

    private Execution newExecution(final String idempotencyKey) {
        return Execution.createForSource(
                idempotencyKey,
                "java21-junit",
                "student-1",
                "course-1",
                TestOrganizationIds.ORGANIZATION_ID,
                "fingerprint"
        );
    }

    private ExecutionEntity save(final Execution execution, final ExecutionStatus status,
                                  final String stdout, final String stderr, final Integer exitCode) {
        final ExecutionEntity entity = ExecutionEntity.fromDomain(execution);
        entity.setStatus(status.name());
        entity.setStdout(stdout);
        entity.setStderr(stderr);
        entity.setToolExitCode(exitCode);
        return springDataRepository.save(entity);
    }
}
