package ar.edu.utn.frc.tup.p4.agent.analysis;

/** How an analysis evaluation ended (D51); NOT_APPLICABLE is decided elsewhere. */
public enum AnalysisOutcome {
    /** The tool ran and the report was turned into a score. */
    GRADED,
    /** Tool does not apply to the submission (e.g. no sources or unsupported language). */
    NOT_APPLICABLE,
    /** Technical failure: there is no score, never a zero grade. */
    ERROR
}
