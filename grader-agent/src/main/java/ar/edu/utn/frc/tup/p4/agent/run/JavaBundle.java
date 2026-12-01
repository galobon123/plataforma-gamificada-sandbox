package ar.edu.utn.frc.tup.p4.agent.run;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.apache.commons.compress.archivers.tar.TarArchiveEntry;
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream;

/**
 * Builds the bundle tar of a Spring Boot exercise: the project of the student with the hidden tests laid over it. The
 * project keeps its layout, because the runner compiles every {@code .java} it finds and stages every
 * {@code src/main/resources} onto the classpath.
 *
 * <p>Build output, the version control folder and the wrapper are left out; a project that does not fit the caps of
 * the supervisor is refused, never cut.
 */
public final class JavaBundle {

    /** Files of the project that can take part in a Spring Boot exercise. */
    private static final List<String> KEPT_EXTENSIONS = List.of(".java", ".properties", ".sql", ".yml", ".yaml",
            ".json", ".xml", ".txt", ".csv", ".html");
    /** Directories that never travel. */
    private static final List<String> SKIPPED = List.of("target/", ".git/", ".idea/", ".mvn/", "node_modules/",
            "build/");
    /** Folder of the teacher material, which the runner must never compile. */
    private static final String TEACHER = "tests/";

    private JavaBundle() {
    }

    /**
     * Joins the project of the student and the hidden tests.
     *
     * @param sourceTarball the GitHub tarball of the commit of the student, gzip or plain
     * @param testsTar      the plain tar made by {@link TestsArchive#repack(byte[], String, TestLanguage)}
     * @return a plain tar for the supervisor
     * @throws RunException if a tar is unreadable, unsafe or the result breaks a cap
     */
    public static byte[] assemble(byte[] sourceTarball, byte[] testsTar) throws RunException {
        Map<String, byte[]> files = new LinkedHashMap<>();
        collect(sourceTarball, files, false);
        collect(testsTar, files, true);
        if (files.keySet().stream().noneMatch(name -> name.endsWith(".java"))) {
            throw new RunException("the Java bundle has no source file");
        }
        return BundleTar.write(files);
    }

    private static void collect(byte[] tar, Map<String, byte[]> files, boolean hidden) throws RunException {
        try (TarArchiveInputStream input = TarInput.open(new ByteArrayInputStream(tar), VitestBundle.MAX_SCAN_BYTES)) {
            int scanned = 0;
            long kept = 0;
            TarArchiveEntry entry = input.getNextEntry();
            while (entry != null) {
                scanned++;
                if (scanned > VitestBundle.MAX_SCAN_ENTRIES) {
                    throw new RunException("the Java archive has too many entries");
                }
                kept += collectFile(input, entry, files, hidden, kept);
                entry = input.getNextEntry();
            }
        } catch (IOException | RuntimeException failure) {
            throw new RunException("the Java archive could not be read", failure);
        }
    }

    private static long collectFile(TarArchiveInputStream input, TarArchiveEntry entry, Map<String, byte[]> files,
                                    boolean hidden, long kept) throws IOException, RunException {
        if (entry.isDirectory()) {
            return 0;
        }
        if (!entry.isFile() || entry.isSymbolicLink() || entry.isLink()) {
            throw new RunException("the Java archive contains a link or special entry");
        }
        List<String> parts = ArchiveNames.segments(entry.getName());
        // The GitHub tarball wraps everything in one directory named after the repository.
        String name = String.join("/", hidden ? parts : parts.subList(Math.min(1, parts.size()), parts.size()));
        if (!kept(name, hidden)) {
            return 0;
        }
        if (entry.getSize() < 0 || entry.getSize() > VitestBundle.MAX_TAR_BYTES - kept
                || files.size() >= VitestBundle.MAX_ENTRIES) {
            throw new RunException("the Java archive exceeds the bundle limits");
        }
        byte[] content = input.readNBytes((int) entry.getSize());
        if (content.length != entry.getSize() || files.putIfAbsent(name, content) != null) {
            throw new RunException("the Java archive is truncated or repeats a file");
        }
        return content.length;
    }

    private static boolean kept(String name, boolean hidden) {
        if (hidden) {
            return TestLanguage.JAVA.keeps(name);
        }
        if (name.startsWith(TEACHER) || SKIPPED.stream().anyMatch(name::contains)) {
            return false;
        }
        return KEPT_EXTENSIONS.stream().anyMatch(name::endsWith);
    }
}
