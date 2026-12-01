package ar.edu.utn.frc.tup.p4.grading.adapter.persistence;

import ar.edu.utn.frc.tup.p4.TestOrganizationIds;

import org.junit.jupiter.api.Test;

import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;

/**
 * Unit tests for {@link ChallengeTargetAssignmentsAdapter#delete}: a single delete with no
 * existence check first (issue #483, O4-013).
 */
class ChallengeTargetAssignmentsAdapterTest {

    @Test
    void deleteIssuesDeleteByIdAndFlushWithoutCheckingExistence() {
        final ChallengeTargetAssignmentRepository repository = mock(ChallengeTargetAssignmentRepository.class);
        final ChallengeTargetAssignmentsAdapter adapter = new ChallengeTargetAssignmentsAdapter(repository);
        final ChallengeTargetAssignmentEntity.ChallengeTargetAssignmentId id =
                new ChallengeTargetAssignmentEntity.ChallengeTargetAssignmentId(
                TestOrganizationIds.ORGANIZATION_ID,
                "owner/tests",
                "ej1"
        );

        adapter.delete("owner/tests", "ej1", TestOrganizationIds.ORGANIZATION_ID);

        final var order = inOrder(repository);
        order.verify(repository).deleteById(id);
        order.verify(repository).flush();
        verifyNoMoreInteractions(repository);
    }
}
