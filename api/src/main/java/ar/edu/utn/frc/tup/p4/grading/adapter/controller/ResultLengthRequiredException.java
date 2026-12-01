package ar.edu.utn.frc.tup.p4.grading.adapter.controller;

/**
 * Signals that the result request declares no usable Content-Length: missing
 * or chunked (HU-3.1-T5).
 */
public final class ResultLengthRequiredException extends RuntimeException {

    /** Serialization version identifier. */
    private static final long serialVersionUID = 1L;

    /** Creates the exception. */
    public ResultLengthRequiredException() {
        super("The result request must declare a Content-Length");
    }
}
