package ar.edu.utn.frc.tup.p4.agent.run;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.FileSystems;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.PosixFilePermission;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.apache.commons.compress.archivers.tar.TarArchiveEntry;
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream;
import org.apache.commons.compress.archivers.tar.TarConstants;

/**
 * Lays out the material of one run under the work directory: the student
 * project and {@code suites.json} in {@code input}, an empty {@code output}.
 *
 * <p>The work directory is the one the grading workflow mounts into the agent
 * at the same path as on the host ({@code GRADER_WORK_DIR}), because the
 * runner container binds these exact paths from the host's Docker daemon.
 */
// The single coordinator of the run's workdir: creates run-*, slices/extracts the source archive, validates
// tar entry invariants and paths, writes suites.json and applies permissions.
@SuppressWarnings("PMD.GodClass")
public final class SourceArchive {

    /** PROVISIONAL: most entries in the student archive. */
    static final int MAX_ENTRIES = 5000;
    /** PROVISIONAL: most bytes in all the student files together. */
    static final long MAX_TOTAL_BYTES = 50L * 1024 * 1024;
    /** PROVISIONAL: most bytes in one student file. */
    static final long MAX_FILE_BYTES = 10L * 1024 * 1024;
    /** PROVISIONAL: deepest student entry, in path elements. */
    static final int MAX_DEPTH = 32;
    /** PROVISIONAL: longest student entry name, in UTF-8 bytes. */
    static final int MAX_NAME_BYTES = 256;

    /**
     * Most bytes an entry adds beyond its data: a 512-byte header, up to 511
     * bytes of padding, and a PAX header (512 plus one padded record) for a
     * long name, which fits in 1024.
     */
    private static final long ENTRY_OVERHEAD_BYTES = 2048L;
    /** Bytes read from the archive: the files plus each entry's overhead. */
    private static final long SCAN_LIMIT = MAX_TOTAL_BYTES + MAX_ENTRIES * ENTRY_OVERHEAD_BYTES;
    /** Name of the file with the suites, in the input folder. */
    static final String SUITES_FILE = "suites.json";
    /** Prefix of the folder of one run. */
    private static final String RUN_PREFIX = "run-";
    /** Folder read by the runner as the student project. */
    private static final String INPUT = "input";
    /** Folder the runner writes results.json to. */
    private static final String OUTPUT = "output";
    /** Read for everyone, write for the owner. */
    private static final Set<PosixFilePermission> FILE_PERMS = PosixFilePermissions.fromString("rw-r--r--");
    /** Traversable for everyone, write for the owner. */
    private static final Set<PosixFilePermission> DIR_PERMS = PosixFilePermissions.fromString("rwxr-xr-x");
    /** The runner user (uid 1000) writes here and the agent (another uid) reads. */
    private static final Set<PosixFilePermission> OUTPUT_PERMS = PosixFilePermissions.fromString("rwxrwxrwx");
    /** Whether the work directory file system knows POSIX permissions. */
    private static final boolean POSIX = FileSystems.getDefault().supportedFileAttributeViews().contains("posix");

    private SourceArchive() {
    }

    /**
     * Where one run keeps its files.
     *
     * @param runDir    folder of the run, deleted on {@link #close()}
     * @param inputDir  student project and suites.json, bound read-only
     * @param outputDir where results.json appears, bound read-write
     */
    public record PreparedInput(Path runDir, Path inputDir, Path outputDir) implements AutoCloseable {

        /** Deletes the run folder, as far as the permissions allow. */
        @Override
        public void close() {
            try {
                Files.walkFileTree(runDir, new SimpleFileVisitor<>() {
                    @Override
                    public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                        return delete(file);
                    }

                    @Override
                    public FileVisitResult postVisitDirectory(Path dir, IOException failure) {
                        return delete(dir);
                    }

                    @Override
                    public FileVisitResult visitFileFailed(Path file, IOException failure) {
                        return FileVisitResult.CONTINUE;
                    }
                });
            } catch (IOException e) {
                // A failed sweep of a scratch folder is not a failed run.
                runDir.toFile().deleteOnExit();
            }
        }

        private static FileVisitResult delete(Path path) {
            try {
                Files.deleteIfExists(path);
            } catch (IOException e) {
                return FileVisitResult.SKIP_SUBTREE;
            }
            return FileVisitResult.CONTINUE;
        }
    }

    /**
     * Creates the folders of a run under the work directory.
     *
     * @param workDir existing folder, same path on host and agent
     * @return the folders of the run, empty; close it to delete them
     * @throws RunException if the folders cannot be created
     */
    public static PreparedInput open(Path workDir) throws RunException {
        Path runDir;
        try {
            runDir = Files.createTempDirectory(workDir.toAbsolutePath().normalize(), RUN_PREFIX);
        } catch (IOException e) {
            throw new RunException("run folder could not be created", e);
        }
        PreparedInput prepared = new PreparedInput(runDir, runDir.resolve(INPUT), runDir.resolve(OUTPUT));
        try {
            Files.createDirectory(prepared.inputDir());
            Files.createDirectory(prepared.outputDir());
        } catch (IOException e) {
            prepared.close();
            throw new RunException("run folder could not be created", e);
        }
        return prepared;
    }

    /**
     * Extracts the student archive and writes the suites.
     *
     * @param prepared   the folders from {@link #open}, closed by the caller
     * @param sourceTar  the student {@code source.tar}, plain or gzip
     * @param suitesJson bytes of {@code suites.json}
     * @throws RunException if the archive is unsafe, over a cap or cannot be read
     */
    public static void fill(PreparedInput prepared, InputStream sourceTar, byte[] suitesJson)
            throws RunException {
        fill(prepared, sourceTar, suitesJson, true);
    }

    /**
     * Extracts the student archive alone, for a run that has no suites (the analysis path).
     *
     * @param prepared  the folders from {@link #open}, closed by the caller
     * @param sourceTar the student {@code source.tar}, plain or gzip
     * @throws RunException if the archive is unsafe, over a cap or cannot be read
     */
    public static void fill(PreparedInput prepared, InputStream sourceTar) throws RunException {
        fill(prepared, sourceTar, null, false);
    }

    private static void fill(PreparedInput prepared, InputStream sourceTar, byte[] suitesJson,
                             boolean withSuites)
            throws RunException {
        try {
            extract(sourceTar, prepared.inputDir(), withSuites);
            if (withSuites) {
                Files.write(prepared.inputDir().resolve(SUITES_FILE), suitesJson, StandardOpenOption.CREATE_NEW);
            }
            applyPermissions(prepared);
        } catch (IOException | RuntimeException e) {
            // A malformed header can also surface unchecked from the tar reader.
            throw new RunException("source archive could not be extracted", e);
        }
    }

    private static void extract(InputStream sourceTar, Path inputDir, boolean withSuites)
            throws IOException, RunException {
        Set<String> seen = new HashSet<>();
        long total = 0;
        try (TarArchiveInputStream in = TarInput.open(sourceTar, SCAN_LIMIT)) {
            TarArchiveEntry entry = in.getNextEntry();
            while (entry != null) {
                List<String> segments = ArchiveNames.segments(entry.getName());
                if (!segments.isEmpty()) {
                    check(segments, seen, withSuites);
                    total += store(in, entry, inputDir.resolve(String.join("/", segments)), total);
                }
                entry = in.getNextEntry();
            }
        }
    }

    private static void check(List<String> segments, Set<String> seen, boolean withSuites) throws RunException {
        if (seen.size() >= MAX_ENTRIES) {
            throw new RunException("source archive has too many entries");
        }
        if (segments.size() > MAX_DEPTH) {
            throw new RunException("source archive has a path that is too deep");
        }
        if (ArchiveNames.utf8Length(segments) > MAX_NAME_BYTES) {
            throw new RunException("source archive has a name that is too long");
        }
        if (!seen.add(String.join("/", segments))) {
            throw new RunException("source archive repeats an entry");
        }
        if (withSuites && segments.size() == 1 && SUITES_FILE.equals(segments.get(0))) {
            throw new RunException("source archive collides with suites.json");
        }
    }

    private static long store(TarArchiveInputStream in, TarArchiveEntry entry, Path target, long totalSoFar)
            throws IOException, RunException {
        byte flag = entry.getLinkFlag();
        boolean directory = flag == TarConstants.LF_DIR
                || (flag == TarConstants.LF_OLDNORM && entry.getName().endsWith("/"));
        if (directory) {
            Files.createDirectories(target);
            return 0;
        }
        if (flag != TarConstants.LF_NORMAL && flag != TarConstants.LF_OLDNORM) {
            throw new RunException("source archive has a link or special entry");
        }
        if (entry.getSize() > MAX_FILE_BYTES || totalSoFar + entry.getSize() > MAX_TOTAL_BYTES) {
            throw new RunException("source archive is over a size limit");
        }
        Files.createDirectories(target.getParent());
        try (OutputStream out = Files.newOutputStream(target, StandardOpenOption.CREATE_NEW)) {
            long copied = in.transferTo(out);
            if (copied != entry.getSize()) {
                throw new RunException("source archive ended inside a file");
            }
            return copied;
        }
    }

    private static void applyPermissions(PreparedInput prepared) throws IOException {
        if (!POSIX) {
            return;
        }
        Files.walkFileTree(prepared.inputDir(), new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) throws IOException {
                Files.setPosixFilePermissions(dir, DIR_PERMS);
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                Files.setPosixFilePermissions(file, FILE_PERMS);
                return FileVisitResult.CONTINUE;
            }
        });
        Files.setPosixFilePermissions(prepared.outputDir(), OUTPUT_PERMS);
    }
}
