package ar.edu.utn.frc.tup.p4.agent.run;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.stream.Stream;
import java.util.zip.GZIPOutputStream;
import org.apache.commons.compress.archivers.tar.TarArchiveEntry;
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream;
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Boundary, decompression bomb prevention, and stream sniff tests for {@link TarInput}.
 * Tests magic byte identification, stream capping on read/skip, exact boundaries,
 * empty streams, and close delegation.
 */
class TarInputBoundaryTest {

    @ParameterizedTest
    @MethodSource("notGzip")
    @DisplayName("A stream without the full gzip magic is read as a plain tar")
    void withoutTheFullGzipMagicItIsPlain(byte[] bytes) throws IOException {
        try (TarArchiveInputStream in = TarInput.open(new ByteArrayInputStream(bytes), 100)) {
            assertThat(in.getNextEntry()).isNull();
        }
    }

    static Stream<byte[]> notGzip() {
        return Stream.of(new byte[0], new byte[]{0x1f}, new byte[]{0x1f, 0x00, 0x00, 0x00});
    }

    @Nested
    @DisplayName("Decompression byte capping (Capped InputStream)")
    class CappedStreamBoundaries {

        @Test
        @DisplayName("Stream skip operation also consumes and enforces byte budget")
        void skipConsumesBudget() throws IOException {
            byte[] tar = createSimpleTar("big.txt", "A".repeat(2048));

            assertThatThrownBy(() -> {
                try (TarArchiveInputStream in = TarInput.open(new ByteArrayInputStream(tar), 600)) {
                    TarArchiveEntry entry = in.getNextEntry();
                    assertThat(entry).isNotNull();
                    in.skip(2000);
                }
            }).isInstanceOf(IOException.class)
              .hasMessageContaining("archive is larger than the scan limit");
        }

        @Test
        @DisplayName("Decompression bomb: small gzip decompressing to large stream is halted by cap")
        void decompressionBombStoppedByCap() throws IOException {
            // 50,000 identical characters compress to a tiny gzip
            byte[] bigTar = createSimpleTar("zeros.bin", "0".repeat(50_000));
            byte[] compressed = gzip(bigTar);

            // Cap at 1000 uncompressed bytes
            assertThatThrownBy(() -> {
                try (TarArchiveInputStream in = TarInput.open(new ByteArrayInputStream(compressed), 1000)) {
                    in.getNextEntry();
                    in.readAllBytes();
                }
            }).isInstanceOf(IOException.class)
              .hasMessageContaining("archive is larger than the scan limit");
        }
    }

    @Nested
    @DisplayName("Lifecycle and delegate closing")
    class LifecycleAndClosing {

        @Test
        @DisplayName("Closing TarArchiveInputStream closes the underlying source InputStream")
        void closingTarClosesSource() throws IOException {
            TestTrackingInputStream trackingSource = new TestTrackingInputStream(new ByteArrayInputStream(createSimpleTar("f.txt", "c")));
            try (TarArchiveInputStream in = TarInput.open(trackingSource, 10_000)) {
                in.getNextEntry();
            }
            assertThat(trackingSource.isClosed()).isTrue();
        }
    }

    private static byte[] createSimpleTar(String name, String content) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (TarArchiveOutputStream tarOut = new TarArchiveOutputStream(out)) {
            TarArchiveEntry entry = new TarArchiveEntry(name);
            byte[] bytes = content.getBytes();
            entry.setSize(bytes.length);
            tarOut.putArchiveEntry(entry);
            tarOut.write(bytes);
            tarOut.closeArchiveEntry();
            tarOut.finish();
        }
        return out.toByteArray();
    }

    private static byte[] gzip(byte[] input) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (GZIPOutputStream gz = new GZIPOutputStream(out)) {
            gz.write(input);
        }
        return out.toByteArray();
    }

    private static final class TestTrackingInputStream extends InputStream {
        private final InputStream delegate;
        private boolean closed = false;

        TestTrackingInputStream(InputStream delegate) {
            this.delegate = delegate;
        }

        @Override
        public int read() throws IOException {
            return delegate.read();
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            return delegate.read(b, off, len);
        }

        @Override
        public void close() throws IOException {
            closed = true;
            delegate.close();
        }

        boolean isClosed() {
            return closed;
        }
    }
}
