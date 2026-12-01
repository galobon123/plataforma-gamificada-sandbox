package ar.edu.utn.frc.tup.p4.executions.adapter.controller;

import ar.edu.utn.frc.tup.p4.TestOrganizationIds;

import ar.edu.utn.frc.tup.p4.authz.OrganizationContext;
import ar.edu.utn.frc.tup.p4.executions.domain.ExecutionSearchCriteria;
import ar.edu.utn.frc.tup.p4.executions.domain.ExecutionStatus;
import ar.edu.utn.frc.tup.p4.executions.domain.TeacherExecutionPage;
import ar.edu.utn.frc.tup.p4.executions.domain.TeacherExecutionSummary;
import ar.edu.utn.frc.tup.p4.executions.domain.port.ExecutionSearch;
import ar.edu.utn.frc.tup.p4.shared.errors.ApiException;
import ar.edu.utn.frc.tup.p4.shared.errors.ErrorCode;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class ListTeacherExecutionsQueryTest {

    private static final Instant T0 = Instant.parse("2026-10-01T10:00:00Z");

    private final ExecutionSearch search = mock(ExecutionSearch.class);
    private final OrganizationContext organizationContext = mock(OrganizationContext.class);
    private ListTeacherExecutionsQuery query;

    @org.junit.jupiter.api.BeforeEach
    void setUp() {
        when(organizationContext.currentOrganizationId()).thenReturn(TestOrganizationIds.ORGANIZATION_ID);
        query = new ListTeacherExecutionsQuery(search, organizationContext);
    }

    private static ExecutionSearchCriteria criteria(final Instant from, final Instant to) {
        return new ExecutionSearchCriteria("owner/tests", "tp1/grading.yml", null, from, to, null);
    }

    private static TeacherExecutionSummary row(final String state, final String agentStatus,
                                               final Instant completedAt) {
        return new TeacherExecutionSummary(UUID.randomUUID(), "att-1", state, agentStatus, T0, completedAt, 0);
    }

    @Test
    void mapsEveryRowAndComputesThePageMetadata() {
        final ExecutionSearchCriteria criteria = criteria(null, null);
        when(search.search(criteria, 1, 2,
                TestOrganizationIds.ORGANIZATION_ID)).thenReturn(new TeacherExecutionPage(
                List.of(row("COMPLETED", "COMPLETED", T0.plusSeconds(90)), row("RUNNING", null, null)), 5));

        final TeacherExecutionPageResponse page = query.search(criteria, 1, 2);

        assertThat(page.page()).isEqualTo(1);
        assertThat(page.size()).isEqualTo(2);
        assertThat(page.totalElements()).isEqualTo(5);
        assertThat(page.totalPages()).isEqualTo(3);
        assertThat(page.items()).extracting(TeacherExecutionResponse::status)
                .containsExactly("COMPLETED", "RUNNING");
    }

    @Test
    void reportsZeroPagesForAnEmptyResult() {
        when(search.search(any(), anyInt(), anyInt(), any())).thenReturn(new TeacherExecutionPage(List.of(), 0));

        final TeacherExecutionPageResponse page = query.search(criteria(null, null), 0, 20);

        assertThat(page.items()).isEmpty();
        assertThat(page.totalPages()).isZero();
    }

    @Test
    void rejectsAnInvertedDateRangeWithoutQuerying() {
        assertThatThrownBy(() -> query.search(criteria(T0.plusSeconds(1), T0), 0, 20))
                .isInstanceOfSatisfying(ApiException.class,
                        ex -> assertThat(ex.getCode()).isEqualTo(ErrorCode.VALIDATION_ERROR));
        verifyNoInteractions(search);
    }

    @Test
    void anInfraFailureIsRerunnableAndNamesItsCause() {
        final TeacherExecutionResponse response = TeacherExecutionResponse.from(
                row("INFRA_FAILED", null, T0.plusSeconds(5)));

        assertThat(response.status()).isEqualTo(ExecutionStatus.INTERNAL_ERROR.name());
        assertThat(response.rerunnable()).isTrue();
        assertThat(response.errorCause()).isEqualTo("INFRA_FAILED");
    }

    @Test
    void aTimedOutJobIsRerunnableAndNamesItsCause() {
        final TeacherExecutionResponse response = TeacherExecutionResponse.from(
                row("TIMED_OUT", null, T0.plusSeconds(5)));

        assertThat(response.rerunnable()).isTrue();
        assertThat(response.errorCause()).isEqualTo("TIMED_OUT");
    }

    @Test
    void aCompletedJobWithAnUnmappedAgentStatusIsAnAgentError() {
        final TeacherExecutionResponse response = TeacherExecutionResponse.from(
                row("COMPLETED", "INFRA_ERROR", T0.plusSeconds(5)));

        assertThat(response.status()).isEqualTo(ExecutionStatus.INTERNAL_ERROR.name());
        assertThat(response.rerunnable()).isTrue();
        assertThat(response.errorCause()).isEqualTo("AGENT_ERROR");
    }

    @Test
    void aGradedJobIsNotRerunnableAndHasNoCause() {
        final TeacherExecutionResponse response = TeacherExecutionResponse.from(
                row("COMPLETED", "TIMEOUT", T0.plusMillis(1500)));

        assertThat(response.status()).isEqualTo(ExecutionStatus.TIMEOUT.name());
        assertThat(response.rerunnable()).isFalse();
        assertThat(response.errorCause()).isNull();
        assertThat(response.durationMs()).isEqualTo(1500L);
    }

    @Test
    void aJobInFlightHasNoDuration() {
        final TeacherExecutionResponse response = TeacherExecutionResponse.from(row("DISPATCHED", null, null));

        assertThat(response.status()).isEqualTo(ExecutionStatus.QUEUED.name());
        assertThat(response.durationMs()).isNull();
        assertThat(response.completedAt()).isNull();
        assertThat(response.rerunnable()).isFalse();
    }
}
