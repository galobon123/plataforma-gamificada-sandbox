package ar.edu.utn.frc.tup.p4.grading.adapter.controller;

/**
 * Signals that the declared Content-Length of the result exceeds the cap
 * (HU-3.1-T5); decided without reading the body.
 */
public final class ResultTooLargeException extends RuntimeException {

    /** Serialization version identifier. */
    private static final long serialVersionUID = 1L;

    /** The cap the result went over, in bytes. */
    private final int maxBytes;

    /**
     * @param cap the cap the result went over, in bytes
     */
    public ResultTooLargeException(final int cap) {
        super("The result request exceeds the maximum size");
        this.maxBytes = cap;
    }

    /**
     * @return the cap the result went over, in bytes
     */
    public int getMaxBytes() {
        return maxBytes;
    }
}
