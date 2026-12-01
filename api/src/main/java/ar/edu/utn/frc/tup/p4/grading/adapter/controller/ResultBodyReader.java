package ar.edu.utn.frc.tup.p4.grading.adapter.controller;

import java.io.IOException;
import java.io.InputStream;

/**
 * Reads the body of a result request under the transport rules of
 * HU-3.1-T5: a declared length is required, it is checked against the cap
 * before any byte is read, and the body must arrive complete. It knows no
 * servlet types.
 */
public final class ResultBodyReader {

    /** Largest accepted body, in bytes. */
    private final int maxBytes;

    /**
     * @param max largest accepted body, in bytes
     */
    public ResultBodyReader(final int max) {
        this.maxBytes = max;
    }

    /**
     * Reads exactly the declared bytes. Fails with a length-required, too-large
     * (stream untouched) or incomplete-body exception, all unchecked.
     *
     * @param declaredLength the Content-Length of the request; negative when absent
     * @param in the request body
     * @return the body bytes
     */
    public byte[] read(final long declaredLength, final InputStream in) {
        if (declaredLength < 0) {
            throw new ResultLengthRequiredException();
        }
        if (declaredLength > maxBytes) {
            throw new ResultTooLargeException(maxBytes);
        }
        final int length = (int) declaredLength;
        if (length == 0) {
            return new byte[0];
        }
        final byte[] body;
        try {
            body = in.readNBytes(length);
        } catch (IOException ex) {
            throw new ResultBodyIncompleteException(ex);
        }
        if (body.length < length) {
            throw new ResultBodyIncompleteException(null);
        }
        return body;
    }
}
