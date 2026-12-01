package ar.edu.utn.frc.tup.p4.agent.analysis;

import ar.edu.utn.frc.tup.p4.agent.result.CauseCode;

/** The summary the container left is not what the image contract says; nothing in it is trusted. */
final class AnalysisSummaryException extends Exception {

    private static final long serialVersionUID = 1L;

    /** The cause to publish. */
    private final CauseCode causeCode;

    /**
     * Creates the exception.
     *
     * @param message fixed text, never content of the file
     */
    AnalysisSummaryException(String message) {
        super(message);
        this.causeCode = CauseCode.RESULTS_INVALID;
    }

    /**
     * Creates the exception keeping the parser's failure; its message may quote the file, so only the fixed text is published.
     *
     * @param message fixed text, never content of the file
     * @param parsing the parser's failure
     */
    AnalysisSummaryException(String message, Throwable parsing) {
        super(message, parsing);
        this.causeCode = CauseCode.RESULTS_INVALID;
    }

    /**
     * The cause to publish.
     *
     * @return the code
     */
    CauseCode code() {
        return causeCode;
    }
}
