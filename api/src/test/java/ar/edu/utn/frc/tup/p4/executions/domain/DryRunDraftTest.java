package ar.edu.utn.frc.tup.p4.executions.domain;

import ar.edu.utn.frc.tup.p4.TestOrganizationIds;

import java.util.UUID;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Unit tests for the invariants of {@link DryRunDraft} (HU-9.2-T3).
 */
class DryRunDraftTest {

    private static final String SHA = "3f9a1c2e4b5d6f708192a3b4c5d6e7f809102132";

    private static DryRunDraft draftRequestedBy(final String requestedBy) {
        final RepoRef repo = new RepoRef("docente/solucion", SHA);
        return new DryRunDraft(
                UUID.randomUUID(),
                "java21-junit",
                new GradingInputs(repo, repo, "ej1/grading.yml"),
                "schemaVersion: 1",
                "abc",
                requestedBy,
                TestOrganizationIds.ORGANIZATION_ID
        );
    }

    @Test
    void acceptsARequesterOfExactlyTheColumnLength() {
        final String requester = "u".repeat(DryRunDraft.MAX_REQUESTED_BY_LENGTH);

        assertThat(draftRequestedBy(requester).requestedBy()).hasSize(100);
    }

    @Test
    void rejectsARequesterLongerThanTheColumn() {
        final String requester = "u".repeat(DryRunDraft.MAX_REQUESTED_BY_LENGTH + 1);

        assertThatThrownBy(() -> draftRequestedBy(requester))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("requestedBy");
    }
}
