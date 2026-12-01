package ar.edu.utn.frc.tup.p4.agent.run;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import org.apache.commons.compress.archivers.tar.TarArchiveEntry;
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream;
import org.apache.commons.compress.archivers.tar.TarConstants;

/**
 * Builds the bundle tar the layer 1 supervisor reads from stdin for a Vitest job: the JavaScript files of the student
 * tarball with the hidden test files laid over them (a test file replaces a student file with the same path).
 *
 * <p>The {@code .css}, {@code .json} and {@code .html} files of the student come along, because a frontend module
 * imports its styles and data and would not resolve without them; {@code package.json}, its lock and the
 * {@code tsconfig}/{@code jsconfig} files stay out, the image owns that configuration. A bundle still needs at least
 * one Node source or test file.</p>
 *
 * <p>The test files of the student are left out, so the suite that runs is exactly the hidden one; {@code node_modules}
 * and dot directories are left out too, because the image brings its own {@code node_modules}. The result obeys the
 * caps of the supervisor ({@code images/common/supervisor.sh}): 500 entries, 256 bytes per name, 10 levels and 2 MiB
 * for the whole tar. A project that does not fit is refused, not cut, because a cut project would be graded as if it
 * were the one the student wrote.
 */
public final class VitestBundle {

    /** Most entries the supervisor accepts. */
    public static final int MAX_ENTRIES = 500;
    /** Longest entry name, in UTF-8 bytes. */
    public static final int MAX_NAME_BYTES = 256;
    /** Deepest entry, in path elements. */
    public static final int MAX_DEPTH = 10;
    /** Largest bundle tar, in bytes (MAX_BUNDLE_BYTES of the supervisor). */
    public static final long MAX_TAR_BYTES = 2L * 1024 * 1024;

    /** Most uncompressed bytes read from the tarball of the student while looking. */
    static final long MAX_SCAN_BYTES = 256L * 1024 * 1024;
    /** Most entries looked at in the tarball of the student. */
    static final int MAX_SCAN_ENTRIES = 100_000;

    /** Directory the runner never reads from the bundle. */
    private static final String NODE_MODULES = "node_modules";
    /** A Vitest test file by name: the suite the image runs. */
    private static final Pattern TEST_FILE = Pattern.compile(".*\\.(?:test|spec)\\.(?:js|mjs|cjs|ts|mts|cts)");
    /** Runner-owned marker: only trusted hidden TypeScript tests may select the compiler phase. */
    private static final String TYPESCRIPT_MARKER = ".sandbox-typescript";
    /** Files a frontend module imports besides code: styles, data and pages, so {@code import './app.css'} resolves. */
    private static final Pattern ASSET_FILE = Pattern.compile(".*\\.(?:css|json|html)");
    /**
     * Project configuration of the student that Vite or Node would read on their own ({@code type}, {@code imports},
     * compiler options): the image decides those, so it never goes in.
     */
    private static final Pattern PROJECT_CONFIG = Pattern.compile(
            "(?:.*/)?(?:package\\.json|package-lock\\.json|(?:ts|js)config(?:\\.[^/]*)?\\.json)");

    private VitestBundle() {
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
        readSource(sourceTarball, files);
        readTests(testsTar, files);
        if (files.keySet().stream().noneMatch(TestLanguage.JAVASCRIPT::keeps)) {
            throw new RunException("bundle has no Node source or trusted test file");
        }
        return BundleTar.write(files);
    }

    private static void readSource(byte[] tarball, Map<String, byte[]> files) throws RunException {
        try (TarArchiveInputStream in = TarInput.open(new ByteArrayInputStream(tarball), MAX_SCAN_BYTES)) {
            int scanned = 0;
            TarArchiveEntry entry = in.getNextEntry();
            while (entry != null) {
                scanned++;
                if (scanned > MAX_SCAN_ENTRIES) {
                    throw new RunException("source archive has too many entries to scan");
                }
                keepSource(in, entry, files);
                entry = in.getNextEntry();
            }
        } catch (IOException | RuntimeException e) {
            // A malformed header can also surface unchecked from the tar reader.
            throw new RunException("source archive could not be read", e);
        }
    }

    private static void keepSource(TarArchiveInputStream in, TarArchiveEntry entry, Map<String, byte[]> files)
            throws IOException, RunException {
        List<String> segments = ArchiveNames.segments(entry.getName());
        // The first segment is the owner-repo-sha folder GitHub adds.
        if (segments.size() < 2 || !isRegular(entry)) {
            return;
        }
        List<String> relative = segments.subList(1, segments.size());
        String name = String.join("/", relative);
        if (!isCodeOrAsset(name) || isIgnored(relative) || TEST_FILE.matcher(name).matches()) {
            return;
        }
        files.put(name, readFile(in, entry, "source archive"));
    }

    private static void readTests(byte[] tar, Map<String, byte[]> files) throws RunException {
        boolean typescriptTests = false;
        try (TarArchiveInputStream in = new TarArchiveInputStream(new ByteArrayInputStream(tar))) {
            TarArchiveEntry entry = in.getNextEntry();
            while (entry != null) {
                if (isRegular(entry)) {
                    // The tests tar was repacked already: its names are relative and safe.
                    String name = String.join("/", ArchiveNames.segments(entry.getName()));
                    typescriptTests |= TEST_FILE.matcher(name).matches()
                            && (name.endsWith(".ts") || name.endsWith(".mts") || name.endsWith(".cts"));
                    files.put(name,
                            readFile(in, entry, "tests archive"));
                }
                entry = in.getNextEntry();
            }
        } catch (IOException | RuntimeException e) {
            throw new RunException("tests archive could not be read", e);
        }
        if (typescriptTests) {
            files.put(TYPESCRIPT_MARKER, new byte[0]);
        }
    }

    private static boolean isCodeOrAsset(String name) {
        return TestLanguage.JAVASCRIPT.keeps(name)
                || ASSET_FILE.matcher(name).matches() && !PROJECT_CONFIG.matcher(name).matches();
    }

    private static boolean isRegular(TarArchiveEntry entry) {
        byte flag = entry.getLinkFlag();
        return (flag == TarConstants.LF_NORMAL || flag == TarConstants.LF_OLDNORM) && !entry.getName().endsWith("/");
    }

    private static boolean isIgnored(List<String> relative) {
        if ("hidden".equals(relative.get(0)) || "tests".equals(relative.get(0))) {
            return true;
        }
        for (String segment : relative.subList(0, relative.size() - 1)) {
            if (NODE_MODULES.equals(segment) || segment.startsWith(".")) {
                return true;
            }
        }
        return false;
    }

    private static byte[] readFile(TarArchiveInputStream in, TarArchiveEntry entry, String what)
            throws IOException, RunException {
        if (entry.getSize() > MAX_TAR_BYTES) {
            throw new RunException(what + " has a file over the bundle limit");
        }
        byte[] content = in.readNBytes((int) entry.getSize());
        if (content.length != entry.getSize()) {
            throw new RunException(what + " ended inside a file");
        }
        return content;
    }
}
