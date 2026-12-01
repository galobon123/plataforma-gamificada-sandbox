package ar.edu.utn.frc.tup.p4.grading.adapter.persistence;

import ar.edu.utn.frc.tup.p4.executions.domain.GradingInputs;
import ar.edu.utn.frc.tup.p4.executions.domain.PublicationIdentity;
import ar.edu.utn.frc.tup.p4.executions.domain.RepoRef;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The publication identity of a request is stored on the new job in the nullable columns of V51; a job created
 * without one leaves both columns null, exactly as before.
 */
class GradingJobEntityPublicationTest {

    private static final String SHA = "a".repeat(40);
    private static final GradingInputs INPUTS = new GradingInputs(
            new RepoRef("org/src", SHA), new RepoRef("org/tests", SHA), "tests");
    private static final PublicationIdentity PUBLICATION = new PublicationIdentity(
            "3b1f6c2e-9d4a-3e5b-8c7d-1a2b3c4d5e6f", "0123456789abcdef".repeat(4));

    private static final UUID ORG = UUID.randomUUID();

    @Test
    @DisplayName("a job created with a publication identity stores both values, with or without evaluation_ref")
    void identityIsStored() {
        final GradingJobEntity plain = GradingJobEntity.pending(UUID.randomUUID(), "a1", "java21-junit", INPUTS, 1L,
                null, ORG).withPublication(PUBLICATION);
        final GradingJobEntity withRef = GradingJobEntity.pending(UUID.randomUUID(), "a1", "java21-junit", INPUTS,
                1L, "ref-1", ORG).withPublication(PUBLICATION);

        assertThat(plain.getPublicationId()).isEqualTo(PUBLICATION.publicationId());
        assertThat(plain.getPublicationRevision()).isEqualTo(PUBLICATION.publicationRevision());
        assertThat(plain.getEvaluationRef()).isNull();
        assertThat(withRef.getEvaluationRef()).isEqualTo("ref-1");
        assertThat(withRef.getPublicationId()).isEqualTo(PUBLICATION.publicationId());
        assertThat(withRef.getOrganizationId()).isEqualTo(ORG);
    }

    @Test
    @DisplayName("a job created without a publication identity leaves both columns null")
    void legacyJobHasNoIdentity() {
        final GradingJobEntity job = GradingJobEntity.pending(UUID.randomUUID(), "a1", "java21-junit", INPUTS, 1L, ORG);

        assertThat(job.getPublicationId()).isNull();
        assertThat(job.getPublicationRevision()).isNull();
    }
}
