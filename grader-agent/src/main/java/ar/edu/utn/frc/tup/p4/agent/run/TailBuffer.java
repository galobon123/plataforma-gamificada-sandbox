package ar.edu.utn.frc.tup.p4.agent.run;

import java.nio.charset.StandardCharsets;

/** Keeps the last bytes of a stream, never starting inside a character. */
final class TailBuffer {

    /** Most continuation bytes a split UTF-8 character leaves at the start. */
    private static final int MAX_CONTINUATION = 3;
    /** Mask of the two top bits of a byte. */
    private static final int TOP_BITS = 0xC0;
    /** Top bits of a UTF-8 continuation byte. */
    private static final int CONTINUATION = 0x80;

    /** The kept bytes, from index 0. */
    private final byte[] data;
    /** Bytes kept so far. */
    private int length;
    /** Whether anything was dropped. */
    private boolean cut;

    /**
     * Creates the buffer.
     *
     * @param capacity most bytes kept
     */
    TailBuffer(int capacity) {
        this.data = new byte[capacity];
    }

    /**
     * Adds bytes, dropping the oldest ones past the capacity.
     *
     * @param chunk the bytes just read
     */
    void append(byte[] chunk) {
        int capacity = data.length;
        if (chunk.length >= capacity) {
            cut = cut || length > 0 || chunk.length > capacity;
            System.arraycopy(chunk, chunk.length - capacity, data, 0, capacity);
            length = capacity;
            return;
        }
        int overflow = length + chunk.length - capacity;
        if (overflow > 0) {
            System.arraycopy(data, overflow, data, 0, length - overflow);
            length -= overflow;
            cut = true;
        }
        System.arraycopy(chunk, 0, data, length, chunk.length);
        length += chunk.length;
    }

    /**
     * The kept tail as text.
     *
     * @return the tail, without a broken character at its start
     */
    String text() {
        int start = 0;
        while (cut && start < MAX_CONTINUATION && start < length && (data[start] & TOP_BITS) == CONTINUATION) {
            start++;
        }
        return new String(data, start, length - start, StandardCharsets.UTF_8);
    }

    /**
     * Whether bytes were dropped.
     *
     * @return true if the stream was longer than the capacity
     */
    boolean truncated() {
        return cut;
    }
}
