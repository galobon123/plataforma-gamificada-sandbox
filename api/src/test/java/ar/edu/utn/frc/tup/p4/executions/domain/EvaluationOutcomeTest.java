package ar.edu.utn.frc.tup.p4.executions.domain;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * HU-12.2-T3 (D51): the outcome is derived from the status and whether there is a score.
 */
class EvaluationOutcomeTest {

    @ParameterizedTest
    @EnumSource(value = ExecutionStatus.class, names = {"COMPLETED", "TIMEOUT", "MEMORY_LIMIT"})
    @DisplayName("a terminal run with a score is GRADED")
    void scoredTerminalRunIsGraded(final ExecutionStatus status) {
        assertThat(EvaluationOutcome.of(status, true)).contains(EvaluationOutcome.GRADED);
    }

    @ParameterizedTest
    @EnumSource(value = ExecutionStatus.class, names = {"COMPLETED", "TIMEOUT", "MEMORY_LIMIT"})
    @DisplayName("a terminal run without a score has no outcome")
    void unscoredTerminalRunHasNoOutcome(final ExecutionStatus status) {
        assertThat(EvaluationOutcome.of(status, false)).isEmpty();
    }

    @Test
    @DisplayName("INTERNAL_ERROR is ERROR, with or without a score")
    void internalErrorIsError() {
        assertThat(EvaluationOutcome.of(ExecutionStatus.INTERNAL_ERROR, false)).contains(EvaluationOutcome.ERROR);
        assertThat(EvaluationOutcome.of(ExecutionStatus.INTERNAL_ERROR, true)).contains(EvaluationOutcome.ERROR);
    }

    @ParameterizedTest
    @EnumSource(value = ExecutionStatus.class, names = {"QUEUED", "RUNNING"})
    @DisplayName("a run still in flight has no outcome")
    void inFlightRunHasNoOutcome(final ExecutionStatus status) {
        assertThat(EvaluationOutcome.of(status, true)).isEmpty();
    }

    @Test
    @DisplayName("NOT_APPLICABLE is never derived: it is reserved for a tool that reports it")
    void notApplicableIsNeverDerived() {
        for (final ExecutionStatus status : ExecutionStatus.values()) {
            assertThat(EvaluationOutcome.of(status, true)).isNotEqualTo(Optional.of(EvaluationOutcome.NOT_APPLICABLE));
            assertThat(EvaluationOutcome.of(status, false)).isNotEqualTo(Optional.of(EvaluationOutcome.NOT_APPLICABLE));
        }
    }

    @Test
    @DisplayName("explicit NOT_APPLICABLE is honored")
    void explicitNotApplicableIsHonored() {
        assertThat(EvaluationOutcome.of(ExecutionStatus.COMPLETED, false, "NOT_APPLICABLE"))
                .contains(EvaluationOutcome.NOT_APPLICABLE);
        assertThat(EvaluationOutcome.of(ExecutionStatus.COMPLETED, false, "not_applicable"))
                .contains(EvaluationOutcome.NOT_APPLICABLE);
    }

    @Test
    @DisplayName("INTERNAL_ERROR overrides explicit outcome")
    void internalErrorOverridesExplicitOutcome() {
        assertThat(EvaluationOutcome.of(ExecutionStatus.INTERNAL_ERROR, false, "NOT_APPLICABLE"))
                .contains(EvaluationOutcome.ERROR);
        assertThat(EvaluationOutcome.of(ExecutionStatus.INTERNAL_ERROR, true, "GRADED"))
                .contains(EvaluationOutcome.ERROR);
    }
}
