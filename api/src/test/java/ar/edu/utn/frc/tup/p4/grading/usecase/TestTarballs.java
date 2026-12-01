package ar.edu.utn.frc.tup.p4.grading.usecase;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import org.apache.commons.compress.archivers.tar.TarArchiveEntry;
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream;
import org.apache.commons.compress.compressors.gzip.GzipCompressorOutputStream;

/** Builds in-memory {@code .tar.gz} files for tests. */
public final class TestTarballs {

    private TestTarballs() {
    }

    /** Builds a .tar.gz with the given entries, keyed by their full path. */
    public static byte[] tarGz(final Map<String, String> entries) {
        final ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (TarArchiveOutputStream tar = new TarArchiveOutputStream(new GzipCompressorOutputStream(out))) {
            for (final Map.Entry<String, String> entry : entries.entrySet()) {
                final byte[] body = entry.getValue().getBytes(StandardCharsets.UTF_8);
                final TarArchiveEntry header = new TarArchiveEntry(entry.getKey());
                header.setSize(body.length);
                tar.putArchiveEntry(header);
                tar.write(body);
                tar.closeArchiveEntry();
            }
        } catch (final IOException ex) {
            throw new IllegalStateException(ex);
        }
        return out.toByteArray();
    }
}
