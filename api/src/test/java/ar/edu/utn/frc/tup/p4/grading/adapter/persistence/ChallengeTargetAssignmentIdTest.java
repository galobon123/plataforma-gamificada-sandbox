package ar.edu.utn.frc.tup.p4.grading.adapter.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.p4.TestOrganizationIds;
import ar.edu.utn.frc.tup.p4.grading.adapter.persistence.ChallengeTargetAssignmentEntity.ChallengeTargetAssignmentId;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** The assignment key never carries an unscoped organization. */
class ChallengeTargetAssignmentIdTest {

    @Test
    void rejectsNullOrganizationInConstructor() {
        assertThatThrownBy(() -> new ChallengeTargetAssignmentId(null, "owner/tests", "ej1/grading.yml"))
                .isInstanceOf(NullPointerException.class)
                .hasMessage("organizationId");
    }

    @Test
    void rejectsNullOrganizationInSetter() {
        final ChallengeTargetAssignmentId id = new ChallengeTargetAssignmentId(
                TestOrganizationIds.ORGANIZATION_ID, "owner/tests", "ej1/grading.yml");

        assertThatThrownBy(() -> id.setOrganizationId(null))
                .isInstanceOf(NullPointerException.class)
                .hasMessage("organizationId");
    }

    @Test
    void keepsTheExplicitOrganization() {
        final UUID organizationId = UUID.randomUUID();

        final ChallengeTargetAssignmentId id = new ChallengeTargetAssignmentId(
                organizationId, "owner/tests", "ej1/grading.yml");

        assertThat(id.getOrganizationId()).isEqualTo(organizationId);
        assertThat(id.getTestsRepo()).isEqualTo("owner/tests");
        assertThat(id.getTestsPath()).isEqualTo("ej1/grading.yml");
    }
}
