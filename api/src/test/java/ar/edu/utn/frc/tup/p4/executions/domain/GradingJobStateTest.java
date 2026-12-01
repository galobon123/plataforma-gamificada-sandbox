package ar.edu.utn.frc.tup.p4.executions.domain;

import static ar.edu.utn.frc.tup.p4.executions.domain.GradingJobState.COMPLETED;
import static ar.edu.utn.frc.tup.p4.executions.domain.GradingJobState.DISPATCHED;
import static ar.edu.utn.frc.tup.p4.executions.domain.GradingJobState.INFRA_FAILED;
import static ar.edu.utn.frc.tup.p4.executions.domain.GradingJobState.PENDING;
import static ar.edu.utn.frc.tup.p4.executions.domain.GradingJobState.RUNNING;
import static ar.edu.utn.frc.tup.p4.executions.domain.GradingJobState.TIMED_OUT;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.EnumSet;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * Pins the whole transition table, including the single edge HU-5.6-T8 adds
 * ({@code DISPATCHED -> PENDING}, the redispatch to the other CI).
 */
class GradingJobStateTest {

    private static final Map<GradingJobState, Set<GradingJobState>> ALLOWED = Map.of(
            PENDING, Set.of(DISPATCHED, INFRA_FAILED),
            DISPATCHED, Set.of(RUNNING, INFRA_FAILED, PENDING),
            RUNNING, Set.of(COMPLETED, TIMED_OUT),
            COMPLETED, Set.of(),
            INFRA_FAILED, Set.of(),
            TIMED_OUT, Set.of());

    @Test
    void dispatchedCanGoBackToPendingForARedispatch() {
        assertThat(DISPATCHED.canMoveTo(PENDING)).isTrue();
    }

    @Test
    void everyOtherEdgeIsUnchanged() {
        for (final GradingJobState from : GradingJobState.values()) {
            for (final GradingJobState to : EnumSet.allOf(GradingJobState.class)) {
                assertThat(from.canMoveTo(to))
                        .as("%s -> %s", from, to)
                        .isEqualTo(ALLOWED.get(from).contains(to));
            }
        }
    }
}
