package ar.edu.utn.frc.tup.p4.grading.adapter.persistence;

import ar.edu.utn.frc.tup.p4.grading.GradingProfileFixtures;
import ar.edu.utn.frc.tup.p4.grading.adapter.persistence.GradingJobRepository.CompositionInputsRow;
import ar.edu.utn.frc.tup.p4.grading.domain.composition.CompositionPlan;
import ar.edu.utn.frc.tup.p4.grading.domain.composition.InvalidCompositionPlanException;
import ar.edu.utn.frc.tup.p4.grading.domain.composition.PlanViolation;
import ar.edu.utn.frc.tup.p4.grading.usecase.CompositionPlanReader;
import ar.edu.utn.frc.tup.p4.grading.usecase.TestTarballs;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * The production plan source reads the job's persisted grading_config and tests tarball; it never builds a
 * parallel manifest and never invents a plan for a job whose inputs carry none.
 */
class StoredCompositionPlanSourceTest {

    private static final long JOB = 5L;
    private static final String V1_CONFIG = "{\"schemaVersion\":1,\"profile\":\"java21-junit\",\"suites\":["
            + "{\"id\":\"a-basic\",\"name\":\"A\",\"points\":100,\"select\":{\"classes\":[\"ej4.ABasic\"]},"
            + "\"scoring\":\"proportional\"}]}";
    private static final String V2_CONFIG = V1_CONFIG.substring(0, V1_CONFIG.length() - 1)
            + ",\"suite_to_component\":{\"a-basic\":\"api-a\"}}";
    private static final String EVALUATION = "{\"composition_version\": 2, \"selected_components\": [\"api-a\"],"
            + " \"components\": [{\"component_id\": \"api-a\", \"hidden_tests\": []}]}";

    private final GradingJobRepository repository = mock(GradingJobRepository.class);
    private final StoredCompositionPlanSource source =
            new StoredCompositionPlanSource(repository, GradingProfileFixtures.parser());

    private void jobHas(final String config, final byte[] tarball) {
        final CompositionInputsRow row = mock(CompositionInputsRow.class);
        when(row.getGradingConfig()).thenReturn(config);
        when(row.getTestsTarball()).thenReturn(tarball);
        when(repository.findCompositionInputs(JOB)).thenReturn(Optional.of(row));
    }

    private static byte[] tarball(final boolean withEvaluation) {
        return withEvaluation
                ? TestTarballs.tarGz(Map.of("org-tests-abc/" + CompositionPlanReader.EVALUATION_PATH, EVALUATION))
                : TestTarballs.tarGz(Map.of("org-tests-abc/tests/grading.yml", "schemaVersion: 1\n"));
    }

    @Test
    @DisplayName("a v1 job (no map, no evaluation file) has no plan")
    void v1JobHasNoPlan() {
        jobHas(V1_CONFIG, tarball(false));

        assertThat(source.planOf(JOB)).isEmpty();
    }

    @Test
    @DisplayName("a dispatched v1 job never has its tests tarball read again, even if it is not a .tar.gz")
    void v1JobDoesNotReadTheTarball() {
        jobHas(V1_CONFIG, new byte[] {1, 2, 3});

        assertThat(source.planOf(JOB)).isEmpty();
    }

    @Test
    @DisplayName("a missing job, or one without stored config, has no plan")
    void missingInputsHaveNoPlan() {
        when(repository.findCompositionInputs(JOB)).thenReturn(Optional.empty());
        assertThat(source.planOf(JOB)).isEmpty();

        jobHas(null, null);
        assertThat(source.planOf(JOB)).isEmpty();
    }

    @Test
    @DisplayName("the stored config and tests tarball give the plan")
    void storedInputsGiveThePlan() {
        jobHas(V2_CONFIG, tarball(true));

        final Optional<CompositionPlan> plan = source.planOf(JOB);

        assertThat(plan).isPresent();
        assertThat(plan.get().componentOf("a-basic")).contains("api-a");
    }


    @Test
    @DisplayName("stored stacks on a job without composition inputs are refused, with or without stored config")
    void storedStacksWithoutCompositionAreRefused() {
        final CompositionInputsRow row = mock(CompositionInputsRow.class);
        when(row.getGradingConfig()).thenReturn(V1_CONFIG);
        when(row.getComponentStacks()).thenReturn("{\"api-a\":\"aspnet-core\"}");
        when(repository.findCompositionInputs(JOB)).thenReturn(Optional.of(row));
        assertThatThrownBy(() -> source.planOf(JOB)).isInstanceOfSatisfying(InvalidCompositionPlanException.class,
                ex -> assertThat(ex.violation()).isEqualTo(PlanViolation.COMPOSITION_REQUIRED));

        final CompositionInputsRow undispatched = mock(CompositionInputsRow.class);
        when(undispatched.getComponentStacks()).thenReturn("{\"api-a\":\"aspnet-core\"}");
        when(repository.findCompositionInputs(JOB)).thenReturn(Optional.of(undispatched));
        assertThatThrownBy(() -> source.planOf(JOB)).isInstanceOfSatisfying(InvalidCompositionPlanException.class,
                ex -> assertThat(ex.violation()).isEqualTo(PlanViolation.COMPOSITION_REQUIRED));
    }
    @Test
    @DisplayName("a stored map whose evaluation file is gone fails closed")
    void mapWithoutEvaluationFailsClosed() {
        jobHas(V2_CONFIG, tarball(false));

        assertThatThrownBy(() -> source.planOf(JOB)).isInstanceOf(InvalidCompositionPlanException.class);
    }
}
