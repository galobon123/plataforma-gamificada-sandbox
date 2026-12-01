package ar.edu.utn.frc.tup.p4.agent.run;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.List;
import java.util.Objects;
import org.apache.commons.compress.archivers.tar.TarArchiveEntry;
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream;
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream;
import org.apache.commons.compress.archivers.tar.TarConstants;

/**
 * Re-roots the student's GitHub source tarball at the folder a schema-version 2 composition is graded from.
 *
 * <p>The tarball keeps its first segment (the {@code owner-repo-sha} folder GitHub adds) and loses the source root
 * under it: {@code owner-repo-sha/components/api/src/Exercise/Program.cs} becomes
 * {@code owner-repo-sha/src/Exercise/Program.cs}. Every runtime then reads it exactly as it reads the tarball of a
 * project at the repository root, with its own limits and its own rules for links and special entries, which travel
 * unchanged. Entries outside the source root are dropped: they are not part of the graded project.</p>
 */
public final class SourceRoot {

    /** Most uncompressed bytes read from the archive, the same scan budget the bundles use. */
    private static final long SCAN_LIMIT = VitestBundle.MAX_SCAN_BYTES;
    /** Most entries read from the archive, the same scan budget the bundles use. */
    private static final int SCAN_ENTRIES = VitestBundle.MAX_SCAN_ENTRIES;

    private SourceRoot() {
    }

    /**
     * Keeps only the project under {@code sourceRoot}, at the paths it would have at the repository root.
     *
     * @param source     the student's source tarball, plain or gzip, with the GitHub wrapper folder
     * @param sourceRoot relative folder of the graded project inside the repository, never {@code "."}
     * @return a plain tar with the wrapper folder and the project directly under it
     * @throws RunException if the root is unsafe, the archive cannot be read or nothing lives under the root
     */
    public static byte[] reroot(byte[] source, String sourceRoot) throws RunException {
        List<String> root = ArchiveNames.segments(Objects.requireNonNull(sourceRoot, "sourceRoot"));
        if (root.isEmpty()) {
            throw new RunException("the source root must be a folder of the repository");
        }
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        int files = 0;
        try (TarArchiveInputStream in = TarInput.open(new ByteArrayInputStream(source), SCAN_LIMIT);
             TarArchiveOutputStream out = new TarArchiveOutputStream(bytes)) {
            out.setLongFileMode(TarArchiveOutputStream.LONGFILE_POSIX);
            out.setBigNumberMode(TarArchiveOutputStream.BIGNUMBER_POSIX);
            int scanned = 0;
            TarArchiveEntry entry = in.getNextEntry();
            while (entry != null) {
                scanned++;
                if (scanned > SCAN_ENTRIES) {
                    throw new RunException("the source archive has too many entries");
                }
                List<String> segments = ArchiveNames.segments(entry.getName());
                if (isUnder(segments, root)) {
                    copy(in, entry, rerooted(segments, root), out);
                    files += isFile(entry) ? 1 : 0;
                }
                entry = in.getNextEntry();
            }
            out.finish();
        } catch (IOException | RuntimeException failure) {
            throw new RunException("the source archive could not be re-rooted", failure);
        }
        if (files == 0) {
            throw new RunException("the source archive has no file under the source root of the composition");
        }
        return bytes.toByteArray();
    }

    // Under the wrapper folder, the root, and at least one segment more: the root folder itself is not copied.
    private static boolean isUnder(List<String> segments, List<String> root) {
        int start = 1 + root.size();
        return segments.size() > start && segments.subList(1, start).equals(root);
    }

    private static String rerooted(List<String> segments, List<String> root) {
        List<String> rest = segments.subList(1 + root.size(), segments.size());
        return segments.get(0) + "/" + String.join("/", rest);
    }

    private static boolean isFile(TarArchiveEntry entry) {
        byte flag = entry.getLinkFlag();
        return (flag == TarConstants.LF_NORMAL || flag == TarConstants.LF_OLDNORM) && !entry.getName().endsWith("/");
    }

    // The header keeps its type, link name and mode, so a link or special entry is refused downstream exactly as
    // it would be at the repository root; only its name changes.
    private static void copy(TarArchiveInputStream in, TarArchiveEntry entry, String name, TarArchiveOutputStream out)
            throws IOException, RunException {
        boolean directory = entry.isDirectory();
        TarArchiveEntry copy = new TarArchiveEntry(directory ? name + "/" : name, entry.getLinkFlag());
        copy.setMode(entry.getMode());
        copy.setModTime(0L);
        if (entry.isSymbolicLink() || entry.isLink()) {
            copy.setLinkName(entry.getLinkName());
        }
        if (!directory) {
            copy.setSize(entry.getSize());
        }
        out.putArchiveEntry(copy);
        if (!directory && entry.getSize() > 0) {
            long copied = in.transferTo(out);
            if (copied != entry.getSize()) {
                throw new RunException("the source archive ended inside a file");
            }
        }
        out.closeArchiveEntry();
    }
}
