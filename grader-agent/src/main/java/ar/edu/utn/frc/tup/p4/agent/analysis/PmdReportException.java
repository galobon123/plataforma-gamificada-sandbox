package ar.edu.utn.frc.tup.p4.agent.analysis;

import ar.edu.utn.frc.tup.p4.agent.result.CauseCode;

/** The report is invalid, unexpected or over a bound: nothing is graded. */
final class PmdReportException extends Exception {

    private static final long serialVersionUID = 1L;

    /** Why the report was refused. */
    private final CauseCode reasonCode;

    PmdReportException(CauseCode reason, String message) {
        super(message);
        this.reasonCode = reason;
    }

    PmdReportException(CauseCode reason, String message, Throwable cause) {
        super(message, cause);
        this.reasonCode = reason;
    }

    CauseCode code() {
        return reasonCode;
    }
}
