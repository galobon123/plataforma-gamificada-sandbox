package ar.edu.utn.frc.tup.p4.agent.run;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.zip.GZIPInputStream;
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream;

/** Opens a tar that may be gzip-compressed, bounding what comes out of it. */
final class TarInput {

    /** First byte of the gzip magic. */
    private static final int GZIP_MAGIC_1 = 0x1f;
    /** Second byte of the gzip magic. */
    private static final int GZIP_MAGIC_2 = 0x8b;
    /** Bytes sniffed to tell gzip from plain. */
    private static final int SNIFF = 2;

    private TarInput() {
    }

    /**
     * Opens the archive; reading past {@code maxBytes} uncompressed fails.
     *
     * @param source   the archive, plain or gzip
     * @param maxBytes most uncompressed bytes allowed
     * @return the tar stream; closing it closes the source
     * @throws IOException if the source cannot be read
     */
    static TarArchiveInputStream open(InputStream source, long maxBytes) throws IOException {
        BufferedInputStream buffered = new BufferedInputStream(source);
        buffered.mark(SNIFF);
        int first = buffered.read();
        int second = buffered.read();
        buffered.reset();
        boolean gzip = first == GZIP_MAGIC_1 && second == GZIP_MAGIC_2;
        InputStream raw = gzip ? new GZIPInputStream(buffered) : buffered;
        return new TarArchiveInputStream(new Capped(raw, maxBytes));
    }

    /** Fails with an {@link IOException} past a byte budget. */
    private static final class Capped extends InputStream {

        /** The stream being read. */
        private final InputStream delegate;
        /** Bytes still allowed. */
        private long left;

        Capped(InputStream stream, long budget) {
            this.delegate = stream;
            this.left = budget;
        }

        @Override
        public int read() throws IOException {
            int value = delegate.read();
            if (value >= 0) {
                spend(1);
            }
            return value;
        }

        @Override
        public int read(byte[] target, int offset, int length) throws IOException {
            int count = delegate.read(target, offset, length);
            if (count > 0) {
                spend(count);
            }
            return count;
        }

        @Override
        public long skip(long count) throws IOException {
            long skipped = delegate.skip(count);
            if (skipped > 0) {
                spend(skipped);
            }
            return skipped;
        }

        @Override
        public void close() throws IOException {
            delegate.close();
        }

        private void spend(long bytes) throws IOException {
            left -= bytes;
            if (left < 0) {
                throw new IOException("archive is larger than the scan limit");
            }
        }
    }
}
