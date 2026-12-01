package ar.edu.utn.frc.tup.p4.grading.adapter.persistence;

import ar.edu.utn.frc.tup.p4.TestOrganizationIds;

import ar.edu.utn.frc.tup.p4.authz.OrganizationContext;
import ar.edu.utn.frc.tup.p4.executions.domain.GradingInputs;
import ar.edu.utn.frc.tup.p4.executions.domain.RepoRef;
import ar.edu.utn.frc.tup.p4.grading.domain.port.GradingProfileCatalog;
import ar.edu.utn.frc.tup.p4.grading.usecase.PipelineTargetResolver;
import ar.edu.utn.frc.tup.p4.shared.errors.ApiException;
import ar.edu.utn.frc.tup.p4.shared.errors.ErrorCode;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * HU-12.3-T2 (code review): a job is never saved without its snapshot. A profile missing from the catalog at
 * insert fails the accept with the same 422 as an unknown profile at admission.
 */
class PendingGradingJobsAdapterUnknownProfileTest {

    private static final GradingInputs INPUTS = new GradingInputs(
            new RepoRef("org/student", "a".repeat(40)), new RepoRef("org/tests", "b".repeat(40)),
            "tests/generated");

    private final GradingJobRepository repository = mock(GradingJobRepository.class);
    private final GradingProfileCatalog catalog = mock(GradingProfileCatalog.class);
    private final PendingGradingJobsAdapter adapter =
            new PendingGradingJobsAdapter(repository, mock(PipelineTargetResolver.class), catalog);

    private void assertUnsupportedProfile(final Runnable insert) {
        when(catalog.find("gone")).thenReturn(Optional.empty());

        assertThatThrownBy(insert::run).isInstanceOfSatisfying(ApiException.class, ex -> {
            assertThat(ex.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
            assertThat(ex.getCode()).isEqualTo(ErrorCode.SANDBOX_UNSUPPORTED_LANGUAGE);
        });
        verify(repository, never()).save(any());
    }

    @Test
    void aMissingProfileFailsTheAccept() {
        assertUnsupportedProfile(() -> adapter.insertPendingJob(UUID.randomUUID(), "att-1", "gone", INPUTS,
                TestOrganizationIds.ORGANIZATION_ID));
    }

    @Test
    void aMissingProfileFailsTheAcceptWithAnEvaluationRef() {
        assertUnsupportedProfile(
                () -> adapter.insertPendingJob(UUID.randomUUID(), "att-1", "gone", INPUTS, "ref-1",
                        TestOrganizationIds.ORGANIZATION_ID));
    }
}
