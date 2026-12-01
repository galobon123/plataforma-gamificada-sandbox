package ar.edu.utn.frc.tup.p4.agent.run;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import org.apache.commons.compress.archivers.tar.TarArchiveEntry;
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream;

/** Writes the files of a Vitest bundle as the plain tar the layer 1 supervisor reads, within its caps. */
final class BundleTar {

    /** Bytes of a tar header, and of each of the two end-of-archive blocks. */
    private static final long TAR_BLOCK = 512;

    private BundleTar() {
    }

    /**
     * Checks the caps of the supervisor and writes the tar.
     *
     * @param files the content of each file, by path
     * @return the plain tar
     * @throws RunException if a cap is broken or the tar cannot be written
     */
    static byte[] write(Map<String, byte[]> files) throws RunException {
        check(files);
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (TarArchiveOutputStream out = new TarArchiveOutputStream(bytes)) {
            out.setLongFileMode(TarArchiveOutputStream.LONGFILE_POSIX);
            for (Map.Entry<String, byte[]> file : files.entrySet()) {
                add(out, file.getKey(), file.getValue());
            }
            out.finish();
        } catch (IOException e) {
            throw new RunException("bundle tar could not be written", e);
        }
        if (bytes.size() > VitestBundle.MAX_TAR_BYTES) {
            throw new RunException("bundle is over the " + VitestBundle.MAX_TAR_BYTES + " byte limit of the supervisor");
        }
        return bytes.toByteArray();
    }

    private static void add(TarArchiveOutputStream out, String name, byte[] content) throws IOException {
        TarArchiveEntry entry = new TarArchiveEntry(name);
        entry.setSize(content.length);
        entry.setModTime(0L);
        out.putArchiveEntry(entry);
        out.write(content);
        out.closeArchiveEntry();
    }

    // The caps of the supervisor, checked before writing so the message says which one the project broke.
    private static void check(Map<String, byte[]> files) throws RunException {
        if (files.size() > VitestBundle.MAX_ENTRIES) {
            throw new RunException("bundle has more than " + VitestBundle.MAX_ENTRIES + " JavaScript files");
        }
        long estimate = 2 * TAR_BLOCK;
        for (Map.Entry<String, byte[]> file : files.entrySet()) {
            List<String> segments = ArchiveNames.segments(file.getKey());
            if (ArchiveNames.utf8Length(segments) > VitestBundle.MAX_NAME_BYTES) {
                throw new RunException("bundle has a path that is too long");
            }
            if (segments.size() > VitestBundle.MAX_DEPTH) {
                throw new RunException("bundle has a path that is too deep");
            }
            estimate += TAR_BLOCK + (file.getValue().length + TAR_BLOCK - 1) / TAR_BLOCK * TAR_BLOCK;
        }
        if (estimate > VitestBundle.MAX_TAR_BYTES) {
            throw new RunException("bundle is over the " + VitestBundle.MAX_TAR_BYTES + " byte limit of the supervisor");
        }
    }
}
