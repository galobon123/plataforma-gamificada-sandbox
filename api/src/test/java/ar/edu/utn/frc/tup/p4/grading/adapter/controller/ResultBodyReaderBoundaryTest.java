package ar.edu.utn.frc.tup.p4.grading.adapter.controller;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Boundaries of {@link ResultBodyReader} that {@code ResultBodyReaderTest} does not reach: one byte below the cap
 * and declared lengths so large that a narrowing cast would wrap them under the cap.
 */
class ResultBodyReaderBoundaryTest {

    private static final int MAX_BYTES = 2048;
    private final ResultBodyReader reader = new ResultBodyReader(MAX_BYTES);

    @Test
    @DisplayName("Declared length at maxBytes - 1 is accepted and read completely")
    void justBelowMaxBytesAccepted() {
        TrackedInputStream stream = new TrackedInputStream(new byte[MAX_BYTES - 1]);

        byte[] result = reader.read(MAX_BYTES - 1, stream);

        assertThat(result).hasSize(MAX_BYTES - 1);
        assertThat(stream.wasRead()).isTrue();
    }

    @ParameterizedTest(name = "huge declared length: {0}")
    @ValueSource(longs = {Integer.MAX_VALUE, Long.MAX_VALUE})
    @DisplayName("A huge declared length is ResultTooLargeException and the stream is never read")
    void hugeDeclaredLengthThrowsWithoutReadingStream(final long declared) {
        TrackedInputStream stream = new TrackedInputStream(new byte[100]);

        assertThatThrownBy(() -> reader.read(declared, stream)).isInstanceOf(ResultTooLargeException.class);

        assertThat(stream.wasRead()).isFalse();
    }

    private static final class TrackedInputStream extends InputStream {

        private final InputStream delegate;
        private final AtomicBoolean readInvoked = new AtomicBoolean(false);

        TrackedInputStream(byte[] data) {
            this.delegate = new ByteArrayInputStream(data);
        }

        @Override
        public int read() throws IOException {
            readInvoked.set(true);
            return delegate.read();
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            readInvoked.set(true);
            return delegate.read(b, off, len);
        }

        boolean wasRead() {
            return readInvoked.get();
        }
    }
}
