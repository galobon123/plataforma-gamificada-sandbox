package ar.edu.utn.frc.tup.p4.runner.workspace;

import java.io.BufferedInputStream;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.IntStream;
import org.apache.commons.compress.archivers.tar.TarArchiveEntry;
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream;
import org.apache.commons.compress.archivers.tar.TarConstants;

/**
 * Extracts the hidden tests, which arrive as a tar on standard input, into the working directory of the run.
 *
 * <p>The policy is an allow list: only regular files and directories are accepted. Any link, device, FIFO or
 * sparse entry, any name the supervisor would refuse (see {@link ArchiveEntryName}), a file that appears twice, any
 * parent that is not a real directory and any size over the limits aborts the extraction. A file that already exists
 * at the same path in the working directory is replaced, which is how a hidden test overrides a student file of the
 * same path (otherwise the student could swap a test for one that always passes).
 */
@SuppressWarnings("PMD.CommentSize")
public final class TarExtractor {

    /** Most bytes an empty archive may have: a tar with no entries is a few blocks of zeros. */
    private static final int MAX_EMPTY_ARCHIVE_BYTES = 1024 * 1024;

    /** Size of a tar block. */
    private static final int BLOCK = 512;

    /** Where the magic of a tar header starts. */
    private static final int MAGIC_OFFSET = 257;

    /** The magic of a ustar header (the format of the POSIX and GNU tars). */
    private static final String MAGIC = "ustar";

    /** Bounds the archive must respect. */
    private final TarLimits limits;

    /**
     * Creates an extractor.
     *
     * @param bounds limits on the entries, the names and the sizes
     */
    public TarExtractor(TarLimits bounds) {
        this.limits = bounds;
    }

    /**
     * Extracts the archive into an existing directory. The stream is read to its end of archive but not closed.
     *
     * @param tar       the archive
     * @param targetDir existing directory the entries are extracted into
     * @return paths, relative to the target, of the regular files written, in archive order
     * @throws UnsafeArchiveException if the stream is not a tar or an entry or a size breaks the policy
     * @throws IOException            if the archive cannot be read or the target cannot be written
     */
    public List<Path> extract(InputStream tar, Path targetDir) throws IOException {
        Path root = targetDir.toRealPath();
        Set<Path> written = new LinkedHashSet<>();
        Set<Path> names = new HashSet<>();
        long total = 0;
        int entries = 0;
        TarArchiveInputStream in = new TarArchiveInputStream(requireTar(tar));
        TarArchiveEntry entry = in.getNextEntry();
        while (entry != null) {
            entries++;
            if (entries > limits.maxEntries()) {
                throw new UnsafeArchiveException("the archive has more than " + limits.maxEntries() + " entries");
            }
            Path relative = ArchiveEntryName.relative(entry.getName(), limits);
            if (!relative.toString().isEmpty() && !names.add(relative)) {
                throw UnsafeArchiveException.forEntry(entry.getName(), "appears twice in the archive");
            }
            byte type = entry.getLinkFlag();
            if (type == TarConstants.LF_DIR) {
                WorkspaceFiles.createDirectories(root, relative);
            } else if (type == TarConstants.LF_NORMAL || type == TarConstants.LF_OLDNORM) {
                checkSizes(entry, total);
                total += entry.getSize();
                written.add(relative);
                WorkspaceFiles.writeFile(root, relative, in);
            } else {
                throw UnsafeArchiveException.forEntry(entry.getName(), "is not a regular file nor a directory (type "
                        + (char) type + "): links and special files are refused");
            }
            entry = in.getNextEntry();
        }
        return List.copyOf(written);
    }

    /**
     * The first block of a tar is a header with the {@code ustar} magic at offset 257, or zeros when the archive
     * is empty (and then it must be zeros all the way). Anything else (a compressed archive, garbage) would be read
     * as an archive with no entries, and the run would go on with no hidden tests.
     *
     * @param tar the stream to inspect
     * @return a stream that still starts at the first byte
     * @throws IOException if the stream cannot be read or is not a tar
     */
    private static InputStream requireTar(InputStream tar) throws IOException {
        BufferedInputStream buffered = new BufferedInputStream(tar, BLOCK);
        buffered.mark(BLOCK);
        byte[] block = buffered.readNBytes(BLOCK);
        buffered.reset();
        boolean zeros = block.length == BLOCK && IntStream.range(0, BLOCK).allMatch(i -> block[i] == 0);
        boolean ustar = block.length == BLOCK
                && MAGIC.equals(new String(block, MAGIC_OFFSET, MAGIC.length(), StandardCharsets.US_ASCII));
        if (!zeros && !ustar) {
            throw new UnsafeArchiveException("the stream is not a tar (a compressed archive is refused too)");
        }
        if (zeros) {
            byte[] all = buffered.readNBytes(MAX_EMPTY_ARCHIVE_BYTES + 1);
            if (all.length > MAX_EMPTY_ARCHIVE_BYTES || IntStream.range(0, all.length).anyMatch(i -> all[i] != 0)) {
                throw new UnsafeArchiveException(
                        "the archive starts with an empty block but there is data after it");
            }
            return new ByteArrayInputStream(all);
        }
        return buffered;
    }

    private void checkSizes(TarArchiveEntry entry, long totalSoFar) throws UnsafeArchiveException {
        if (entry.getSize() > limits.maxFileBytes()) {
            throw new UnsafeArchiveException("file '" + entry.getName() + "' declares " + entry.getSize()
                    + " bytes and the limit per file is " + limits.maxFileBytes());
        }
        if (entry.getSize() > limits.maxTotalBytes() - totalSoFar) {
            throw new UnsafeArchiveException("the total size of the files is over the limit of "
                    + limits.maxTotalBytes() + " bytes");
        }
    }
}
