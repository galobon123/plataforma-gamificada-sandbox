package ar.edu.utn.frc.tup.p4.agent.run;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.apache.commons.compress.archivers.tar.TarArchiveEntry;
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream;

/** Bounded .NET source bundle with the trusted private project overlaid under tests/hidden. */
public final class DotnetBundle {
    /** Folder of the student project inside the bundle. */
    private static final String PROJECT = "src/Exercise/";
    /** Static files the service serves itself, including the Swagger UI a student ships. */
    private static final String WWWROOT = PROJECT + "wwwroot/";

    private DotnetBundle() {
    }

    /** Assembles the isolated workspace.
     * @param source GitHub source tarball
     * @param tests validated private test tar, relative to tests_path
     * @return supervisor bundle
     * @throws RunException for unsafe, oversized or incomplete projects
     */
    public static byte[] assemble(byte[] source, byte[] tests) throws RunException {
        return assemble(source, tests, false);
    }

    /** Assembles the workspace of a web service job: the same as {@link #assemble}, plus {@code appsettings*.json}
     * and the static files of {@code wwwroot}.
     * @param source GitHub source tarball
     * @param tests validated private test tar, relative to tests_path
     * @return supervisor bundle
     * @throws RunException for unsafe, oversized or incomplete projects
     */
    public static byte[] assembleWeb(byte[] source, byte[] tests) throws RunException {
        return assemble(source, tests, true);
    }

    private static byte[] assemble(byte[] source, byte[] tests, boolean web) throws RunException {
        Map<String, byte[]> files = new LinkedHashMap<>();
        collect(source, files, new Scope(false, web));
        collect(tests, files, new Scope(true, web));
        for (String required : List.of("tests/hidden/HiddenTests.csproj", "tests/hidden/packages.lock.json")) {
            if (!files.containsKey(required)) {
                throw new RunException("the .NET bundle is missing a required project or lockfile");
            }
        }
        return BundleTar.write(files);
    }

    private static void collect(byte[] tar, Map<String, byte[]> files, Scope scope) throws RunException {
        try (TarArchiveInputStream input = TarInput.open(new ByteArrayInputStream(tar), VitestBundle.MAX_SCAN_BYTES)) {
            int scanned = 0;
            long kept = 0;
            TarArchiveEntry entry = input.getNextEntry();
            while (entry != null) {
                scanned++;
                if (scanned > VitestBundle.MAX_SCAN_ENTRIES) {
                    throw new RunException("the .NET archive has too many entries");
                }
                kept += collectFile(input, entry, files, scope, kept);
                entry = input.getNextEntry();
            }
        } catch (IOException | RuntimeException failure) {
            throw new RunException("the .NET archive could not be read", failure);
        }
    }

    private static long collectFile(TarArchiveInputStream input, TarArchiveEntry entry,
                                    Map<String, byte[]> files, Scope scope, long kept) throws IOException, RunException {
        if (entry.isDirectory()) {
            return 0;
        }
        List<String> parts = ArchiveNames.segments(entry.getName());
        String name = String.join("/", scope.hidden() ? parts : parts.subList(Math.min(1, parts.size()), parts.size()));
        if (!selected(name, scope)) {
            return 0;
        }
        if (!entry.isFile() || entry.isSymbolicLink() || entry.isLink()) {
            throw new RunException("the .NET archive contains a link or special entry");
        }
        if (entry.getSize() < 0 || entry.getSize() > VitestBundle.MAX_TAR_BYTES - kept
                || files.size() >= VitestBundle.MAX_ENTRIES) {
            throw new RunException("the .NET archive exceeds the bundle limits");
        }
        byte[] content = input.readNBytes((int) entry.getSize());
        String target = scope.hidden() ? "tests/" + name : name;
        if (content.length != entry.getSize() || files.putIfAbsent(target, content) != null) {
            throw new RunException("the .NET archive is truncated or repeats a file");
        }
        return content.length;
    }

    private static boolean selected(String name, Scope scope) {
        if (scope.hidden()) {
            return TestLanguage.CSHARP.keeps(name);
        }
        if (!name.startsWith(PROJECT) || name.contains("/bin/") || name.contains("/obj/")
                || name.contains("/TestResults/")) {
            return false;
        }
        return name.endsWith(".cs") || name.endsWith(".resx") || name.endsWith(".txt")
                || scope.web() && (isAppSettings(name) || isStaticFile(name));
    }

    // Everything under wwwroot is served by the service as a static file: without it a page of the student answers 404.
    private static boolean isStaticFile(String name) {
        return name.startsWith(WWWROOT);
    }

    // Only the settings file next to the sources: nested json (launchSettings, lock files) never travels.
    private static boolean isAppSettings(String name) {
        String file = name.substring(PROJECT.length());
        return file.startsWith("appsettings") && file.endsWith(".json") && file.indexOf('/') < 0;
    }

    /**
     * What a tar entry is collected for.
     *
     * @param hidden true for the private tests, false for the student sources
     * @param web    true for a web service job
     */
    private record Scope(boolean hidden, boolean web) {
    }
}
