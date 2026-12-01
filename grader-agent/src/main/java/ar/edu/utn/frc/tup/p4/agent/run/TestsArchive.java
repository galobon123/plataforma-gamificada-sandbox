package ar.edu.utn.frc.tup.p4.agent.run;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.apache.commons.compress.archivers.tar.TarArchiveEntry;
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream;
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream;
import org.apache.commons.compress.archivers.tar.TarConstants;

/**
 * Turns the GitHub tarball of the tests repository into the stdin tar of
 * the runner (contract sections 3 and 4.1): drops the owner-repo-sha prefix,
 * keeps the .java files under the tests path and enforces the stdin caps.
 * Anything else, like grading.yml or JSON cases, would be readable by
 * student code, so it never goes in.
 */
public final class TestsArchive {

    /** Most files the runner accepts on stdin. */
    public static final int MAX_ENTRIES = 500;
    /** Longest entry name, in UTF-8 bytes. */
    public static final int MAX_NAME_BYTES = 256;
    /** Deepest entry, in path elements. */
    public static final int MAX_DEPTH = 10;
    /** Most bytes in all the files together. */
    public static final long MAX_TOTAL_BYTES = 2L * 1024 * 1024;
    /** Most bytes in one file. */
    public static final long MAX_FILE_BYTES = 1024L * 1024;
    /** PROVISIONAL: most uncompressed bytes read from the tarball while looking. */
    static final long MAX_SCAN_BYTES = 256L * 1024 * 1024;
    /** PROVISIONAL: most entries looked at in the tarball. */
    static final int MAX_SCAN_ENTRIES = 100_000;

    private TestsArchive() {
    }

    /**
     * Repacks the tests of a tarball.
     *
     * @param tarball   the GitHub tarball, gzip or plain
     * @param testsPath folder of the tests in the repository
     * @return a plain tar with the paths relative to {@code testsPath}
     * @throws RunException if it is unreadable, breaks a cap or has no test
     */
    public static byte[] repack(byte[] tarball, String testsPath) throws RunException {
        return repack(tarball, testsPath, TestLanguage.JAVA);
    }

    /**
     * Repacks the tests of a tarball, keeping the sources of one language.
     *
     * @param tarball   the GitHub tarball, gzip or plain
     * @param testsPath folder of the tests in the repository
     * @param language  which files are kept
     * @return a plain tar with the paths relative to {@code testsPath}
     * @throws RunException if it is unreadable, breaks a cap or has no test
     */
    public static byte[] repack(byte[] tarball, String testsPath, TestLanguage language) throws RunException {
        List<String> prefix = prefix(testsPath);
        Map<String, byte[]> files = new LinkedHashMap<>();
        try (TarArchiveInputStream in = TarInput.open(new ByteArrayInputStream(tarball), MAX_SCAN_BYTES)) {
            collect(in, prefix, files, language);
        } catch (IOException | RuntimeException e) {
            // A malformed header can also surface unchecked from the tar reader.
            throw new RunException("tests archive could not be read", e);
        }
        if (files.isEmpty()) {
            throw new TestsArchiveEmptyException("tests archive has no test source under the tests path");
        }
        return write(files);
    }

    private static List<String> prefix(String testsPath) throws RunException {
        List<String> prefix = ArchiveNames.segments(testsPath);
        if (prefix.isEmpty()) {
            throw new RunException("tests path is empty");
        }
        return prefix;
    }

    private static void collect(TarArchiveInputStream in, List<String> prefix, Map<String, byte[]> files,
                                      TestLanguage language)
            throws IOException, RunException {
        long total = 0;
        int scanned = 0;
        TarArchiveEntry entry = in.getNextEntry();
        while (entry != null) {
            scanned++;
            if (scanned > MAX_SCAN_ENTRIES) {
                throw new RunException("tests archive has too many entries to scan");
            }
            List<String> relative = underPrefix(entry.getName(), prefix);
            if (!relative.isEmpty()) {
                total += keep(in, entry, relative, files, language, total);
            }
            entry = in.getNextEntry();
        }
    }

    // The validated path after the prefix; empty when not under it. Only
    // that part is validated: the rest of the repository is never read.
    private static List<String> underPrefix(String rawName, List<String> prefix) throws RunException {
        String trimmed = rawName.endsWith("/") ? rawName.substring(0, rawName.length() - 1) : rawName;
        List<String> raw = List.of(trimmed.split("/", -1));
        // The first segment is the owner-repo-sha folder GitHub adds.
        int start = 1 + prefix.size();
        if (raw.size() <= start || !raw.subList(1, start).equals(prefix)) {
            return List.of();
        }
        return ArchiveNames.segments(String.join("/", raw.subList(start, raw.size())));
    }

    private static long keep(TarArchiveInputStream in, TarArchiveEntry entry, List<String> relative,
                             Map<String, byte[]> files, TestLanguage language, long totalSoFar)
            throws IOException, RunException {
        byte flag = entry.getLinkFlag();
        if (flag == TarConstants.LF_DIR) {
            return 0;
        }
        if (flag != TarConstants.LF_NORMAL && flag != TarConstants.LF_OLDNORM) {
            throw new RunException("tests archive has a link or special entry under the tests path");
        }
        if (entry.getName().endsWith("/")) {
            return 0;
        }
        String name = String.join("/", relative);
        if (!language.keeps(name)) {
            return 0;
        }
        check(entry, relative, files, name, totalSoFar);
        byte[] content = in.readNBytes((int) entry.getSize());
        if (content.length != entry.getSize()) {
            throw new RunException("tests archive ended inside a file");
        }
        files.put(name, content);
        return content.length;
    }

    private static void check(TarArchiveEntry entry, List<String> relative, Map<String, byte[]> files,
                              String name, long totalSoFar) throws RunException {
        if (files.size() >= MAX_ENTRIES) {
            throw new RunException("tests archive has more files than the runner accepts");
        }
        if (ArchiveNames.utf8Length(relative) > MAX_NAME_BYTES) {
            throw new RunException("tests archive has a name that is too long");
        }
        if (relative.size() > MAX_DEPTH) {
            throw new RunException("tests archive has a path that is too deep");
        }
        if (files.containsKey(name)) {
            throw new RunException("tests archive repeats a file");
        }
        if (entry.getSize() > MAX_FILE_BYTES) {
            throw new RunException("tests archive has a file over the per-file limit");
        }
        if (totalSoFar + entry.getSize() > MAX_TOTAL_BYTES) {
            throw new RunException("tests archive is over the total size limit");
        }
    }

    private static void add(TarArchiveOutputStream out, String name, byte[] content) throws IOException {
        TarArchiveEntry entry = new TarArchiveEntry(name);
        entry.setSize(content.length);
        entry.setModTime(0L);
        out.putArchiveEntry(entry);
        out.write(content);
        out.closeArchiveEntry();
    }

    private static byte[] write(Map<String, byte[]> files) throws RunException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (TarArchiveOutputStream out = new TarArchiveOutputStream(bytes)) {
            out.setLongFileMode(TarArchiveOutputStream.LONGFILE_POSIX);
            for (Map.Entry<String, byte[]> file : files.entrySet()) {
                add(out, file.getKey(), file.getValue());
            }
            out.finish();
        } catch (IOException e) {
            throw new RunException("tests tar could not be written", e);
        }
        return bytes.toByteArray();
    }
}
