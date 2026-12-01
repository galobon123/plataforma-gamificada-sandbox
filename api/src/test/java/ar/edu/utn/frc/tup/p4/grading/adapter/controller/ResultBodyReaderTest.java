package ar.edu.utn.frc.tup.p4.grading.adapter.controller;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * HU-3.1-T5: the transport rules of the result body (declared length, cap,
 * complete read), with no servlet types.
 */
class ResultBodyReaderTest {

    private static final int MAX = 4096;

    private final ResultBodyReader reader = new ResultBodyReader(MAX);

    /** A stream that fails the test if anyone reads it. */
    private static final class NeverReadStream extends InputStream {
        @Override
        public int read() throws IOException {
            throw new IOException("the stream must not be read");
        }
    }

    /** A stream that fails on the first read. */
    private static final class BrokenStream extends InputStream {
        @Override
        public int read() throws IOException {
            throw new IOException("connection reset");
        }
    }

    @Test
    @DisplayName("a negative declared length is SANDBOX_RESULT_LENGTH_REQUIRED")
    void negativeLengthLengthRequired() {
        assertThatThrownBy(() -> reader.read(-1, new NeverReadStream()))
                .isInstanceOf(ResultLengthRequiredException.class);
    }

    @Test
    @DisplayName("a declared length over the max is SANDBOX_RESULT_TOO_LARGE and the stream is never read")
    void overMaxTooLargeStreamNeverRead() {
        assertThatThrownBy(() -> reader.read(MAX + 1L, new NeverReadStream()))
                .isInstanceOf(ResultTooLargeException.class);
    }

    @Test
    @DisplayName("fewer bytes than declared is SANDBOX_RESULT_BODY_INCOMPLETE")
    void shortBodyIncomplete() {
        assertThatThrownBy(() -> reader.read(10, new ByteArrayInputStream(new byte[3])))
                .isInstanceOf(ResultBodyIncompleteException.class);
    }

    @Test
    @DisplayName("an IOException while reading is SANDBOX_RESULT_BODY_INCOMPLETE with the cause kept")
    void ioExceptionIncomplete() {
        assertThatThrownBy(() -> reader.read(10, new BrokenStream()))
                .isInstanceOf(ResultBodyIncompleteException.class)
                .hasCauseInstanceOf(IOException.class);
    }

    @Test
    @DisplayName("a declared length equal to the max is read in full")
    void exactMaxReturnsBytes() {
        final byte[] sent = new byte[MAX];
        sent[0] = 1;
        sent[MAX - 1] = 2;

        assertThat(reader.read(MAX, new ByteArrayInputStream(sent))).isEqualTo(sent);
    }

    @Test
    @DisplayName("a declared length of zero is an empty array")
    void zeroLengthEmptyArray() {
        assertThat(reader.read(0, new NeverReadStream())).isEmpty();
    }

    @Test
    @DisplayName("only the declared bytes are read when the stream has more")
    void readsOnlyTheDeclaredBytes() {
        assertThat(reader.read(2, new ByteArrayInputStream(new byte[] {1, 2, 3}))).containsExactly(1, 2);
    }
}
