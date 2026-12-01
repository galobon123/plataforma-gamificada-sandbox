package ar.edu.utn.frc.tup.p4.grading.adapter.persistence;

import static org.junit.jupiter.api.Assertions.assertEquals;

import ar.edu.utn.frc.tup.p4.executions.domain.GradingJobState;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Pins the SQL state literals of {@link GradingJobRepository} to {@link GradingJobState}. */
class GradingJobStateLiteralsTest {

    @Test
    @DisplayName("each repository literal is the quoted name of its enum constant")
    void literalsMatchEnum() {
        assertEquals(quoted(GradingJobState.PENDING), GradingJobRepository.STATE_PENDING);
        assertEquals(quoted(GradingJobState.DISPATCHED), GradingJobRepository.STATE_DISPATCHED);
        assertEquals(quoted(GradingJobState.RUNNING), GradingJobRepository.STATE_RUNNING);
        assertEquals(quoted(GradingJobState.COMPLETED), GradingJobRepository.STATE_COMPLETED);
        assertEquals(quoted(GradingJobState.INFRA_FAILED), GradingJobRepository.STATE_INFRA_FAILED);
        assertEquals(quoted(GradingJobState.TIMED_OUT), GradingJobRepository.STATE_TIMED_OUT);
    }

    @Test
    @DisplayName("the terminal list is exactly the states without outgoing transitions")
    void terminalStatesMatchEnum() {
        final String expected = java.util.Arrays.stream(GradingJobState.values())
                .filter(s -> java.util.Arrays.stream(GradingJobState.values()).noneMatch(s::canMoveTo))
                .map(GradingJobStateLiteralsTest::quoted)
                .collect(java.util.stream.Collectors.joining(", ", "(", ")"));
        assertEquals(expected, GradingJobRepository.TERMINAL_STATES);
    }

    private static String quoted(final GradingJobState state) {
        return "'" + state.name() + "'";
    }
}
