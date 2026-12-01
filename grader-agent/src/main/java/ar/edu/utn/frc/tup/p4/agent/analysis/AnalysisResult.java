package ar.edu.utn.frc.tup.p4.agent.analysis;

import java.math.BigDecimal;
import java.util.List;

/**
 * Stable result of an analysis evaluation. A GRADED result has a score and no
 * failure; an ERROR result has a failure and never a score.
 *
 * @param outcome    GRADED or ERROR
 * @param scoreRatio 0..1 with 4 decimals, null on ERROR
 * @param findings   every violation, suppressed ones included
 * @param toolVersion version of the tool that produced the report, null on ERROR
 * @param rules      sorted names of the rules that reported something
 * @param failure    the technical failure, null when GRADED
 */
public record AnalysisResult(AnalysisOutcome outcome, BigDecimal scoreRatio, List<Finding> findings,
        String toolVersion, List<String> rules, AnalysisFailure failure) {

    /** Copies the lists so the result is immutable. */
    public AnalysisResult {
        findings = List.copyOf(findings);
        rules = List.copyOf(rules);
    }
}
