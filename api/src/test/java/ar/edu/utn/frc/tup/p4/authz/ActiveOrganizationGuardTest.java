package ar.edu.utn.frc.tup.p4.authz;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.p4.TestOrganizationIds;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class ActiveOrganizationGuardTest {

    private static final UUID ORGANIZATION_ID = TestOrganizationIds.ORGANIZATION_ID;

    private final OrganizationStatusRepository repository = mock(OrganizationStatusRepository.class);

    private final ActiveOrganizationGuard guard = new ActiveOrganizationGuard(repository);

    @Test
    void letsAnActiveOrganizationThrough() {
        when(repository.isActive(ORGANIZATION_ID)).thenReturn(true);

        assertThatCode(() -> guard.requireActive(ORGANIZATION_ID)).doesNotThrowAnyException();
    }

    @Test
    void rejectsASuspendedOrganizationAsNotFound() {
        when(repository.isActive(ORGANIZATION_ID)).thenReturn(false);

        assertThatThrownBy(() -> guard.requireActive(ORGANIZATION_ID)).isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void rejectsAnOrganizationWithoutAStatusRowAsNotFound() {
        // The repository answers false both for a SUSPENDED row and for a missing one.
        when(repository.isActive(UUID.randomUUID())).thenReturn(false);

        assertThatThrownBy(() -> guard.requireActive(UUID.randomUUID()))
                .isInstanceOf(ResourceNotFoundException.class);
    }
}
