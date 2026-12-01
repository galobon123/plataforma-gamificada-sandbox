package ar.edu.utn.frc.tup.p4.agent.analysis;

import ar.edu.utn.frc.tup.p4.agent.result.CauseCode;

/**
 * Why an analysis ended in {@link AnalysisOutcome#ERROR} (D51).
 *
 * @param code      closed reason, shared with the JUnit path
 * @param cause     short human readable cause
 * @param retryable whether running the evaluation again may succeed
 */
public record AnalysisFailure(CauseCode code, String cause, boolean retryable) {
}
