package ar.edu.utn.frc.tup.p4.executions.domain;

import java.math.BigDecimal;
import java.util.List;

/**
 * @param result normalized result JSON, null until acceptance
 * @param scoreEarned points earned, null until graded
 * @param scoreMax points available, null until graded
 * @param suiteScores score of each suite, empty when not recomputed
 */
// HU-9.2-T6: what the agent reported for a dry-run. Never the tarballs.
public record DryRunOutcome(String result, BigDecimal scoreEarned, BigDecimal scoreMax,
                            List<DryRunSuiteScore> suiteScores) {

    /** Keeps an immutable copy of the suite scores. */
    public DryRunOutcome {
        suiteScores = List.copyOf(suiteScores);
    }
}
