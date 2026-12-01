package ar.edu.utn.frc.tup.p4.grading.usecase;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Optional;
import org.apache.commons.compress.archivers.tar.TarArchiveEntry;
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream;
import org.apache.commons.compress.compressors.gzip.GzipCompressorInputStream;
import org.apache.commons.io.input.BoundedInputStream;

/**
 * Reads one file out of a GitHub {@code .tar.gz}. GitHub wraps everything in
 * a root directory, so the first path component is dropped before matching.
 */
public final class TarballEntryReader {

    /**
     * Largest number of decompressed bytes consumed while looking for the
     * entry (256 MiB): a test-repo tarball is far smaller, and this stops a
     * decompression bomb whose skipped entries would otherwise be inflated.
     */
    static final long MAX_TOTAL_BYTES = 268_435_456L;

    private TarballEntryReader() {
    }

    /**
     * Returns the bytes of one entry.
     *
     * @param tarGz the tarball bytes
     * @param path the entry path, relative to the repository root
     * @param maxBytes the largest accepted entry size
     * @return the entry bytes
     */
    public static byte[] read(final byte[] tarGz, final String path, final int maxBytes) {
        return read(tarGz, path, maxBytes, MAX_TOTAL_BYTES);
    }

    static byte[] read(final byte[] tarGz, final String path, final int maxBytes, final long maxTotalBytes) {
        // Throws TarballEntryException if the entry is absent, too big, unsafe
        // (a '..' in the path) or the bytes are not a readable .tar.gz.
        return find(tarGz, path, maxBytes, maxTotalBytes)
                .orElseThrow(() -> new TarballEntryException("Entry not found in tarball: " + path));
    }

    /**
     * Returns the bytes of an optional entry: its absence is an answer, not an error.
     *
     * @param tarGz the tarball bytes
     * @param path the entry path, relative to the repository root
     * @param maxBytes the largest accepted entry size
     * @return the entry bytes, empty when the tarball has no such entry
     * @throws TarballEntryException when the entry is too big or truncated, the path is unsafe or the bytes are
     *     not a readable .tar.gz
     */
    public static Optional<byte[]> find(final byte[] tarGz, final String path, final int maxBytes) {
        return find(tarGz, path, maxBytes, MAX_TOTAL_BYTES);
    }

    private static Optional<byte[]> find(final byte[] tarGz, final String path, final int maxBytes,
                                         final long maxTotalBytes) {
        if (path.contains("..")) {
            throw new TarballEntryException("Entry path must not contain '..': " + path);
        }
        try (TarArchiveInputStream tar = new TarArchiveInputStream(bounded(tarGz, maxTotalBytes))) {
            TarArchiveEntry entry = tar.getNextEntry();
            while (entry != null) {
                if (!entry.isDirectory() && path.equals(withoutRoot(entry.getName()))) {
                    return Optional.of(readBounded(tar, entry, path, maxBytes));
                }
                entry = tar.getNextEntry();
            }
        } catch (final IOException ex) {
            throw new TarballEntryException("Tarball could not be read as a .tar.gz: " + ex, ex);
        }
        return Optional.empty();
    }

    private static InputStream bounded(final byte[] tarGz, final long maxTotalBytes) throws IOException {
        return BoundedInputStream.builder()
                .setInputStream(new GzipCompressorInputStream(new ByteArrayInputStream(tarGz)))
                .setMaxCount(maxTotalBytes)
                .setOnMaxCount((max, count) -> {
                    throw new TarballEntryException("Tarball exceeds " + max + " decompressed bytes");
                })
                .get();
    }

    private static byte[] readBounded(final TarArchiveInputStream tar, final TarArchiveEntry entry,
                                      final String path, final int maxBytes) throws IOException {
        if (entry.getSize() > maxBytes) {
            throw new TarballEntryException("Entry " + path + " exceeds " + maxBytes + " bytes");
        }
        final byte[] body = tar.readNBytes((int) entry.getSize());
        if (body.length != entry.getSize()) {
            throw new TarballEntryException("Entry " + path + " is truncated: read " + body.length
                    + " of " + entry.getSize() + " bytes");
        }
        return body;
    }

    private static String withoutRoot(final String name) {
        final int slash = name.indexOf('/');
        return slash < 0 ? "" : name.substring(slash + 1);
    }
}
