package ar.edu.utn.frc.tup.p4.agent.run;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/** Splits the name of a tar entry into safe path segments. */
final class ArchiveNames {

    /** Name of the parent directory. */
    private static final String PARENT = "..";
    /** Name of the current directory, dropped from a path. */
    private static final String CURRENT = ".";

    private ArchiveNames() {
    }

    /**
     * Validates a raw entry name and normalizes it.
     *
     * @param rawName name as written in the archive
     * @return its segments, without dots; empty for the root
     * @throws RunException on an absolute path, a parent step or a bad name
     */
    static List<String> segments(String rawName) throws RunException {
        if (rawName.startsWith("/") || rawName.indexOf('\\') >= 0) {
            throw new RunException("archive entry has an absolute or foreign path");
        }
        if (rawName.chars().anyMatch(Character::isISOControl)) {
            throw new RunException("archive entry has a control character");
        }
        String trimmed = rawName.endsWith("/") ? rawName.substring(0, rawName.length() - 1) : rawName;
        List<String> result = new ArrayList<>();
        if (trimmed.isEmpty()) {
            return result;
        }
        for (String part : trimmed.split("/", -1)) {
            if (PARENT.equals(part)) {
                throw new RunException("archive entry climbs out of its root");
            }
            if (part.isEmpty()) {
                throw new RunException("archive entry has an empty path segment");
            }
            if (!CURRENT.equals(part)) {
                result.add(part);
            }
        }
        return result;
    }

    /**
     * Length of the joined path as UTF-8.
     *
     * @param segments the path segments
     * @return bytes of the path joined with slashes
     */
    static int utf8Length(List<String> segments) {
        return String.join("/", segments).getBytes(StandardCharsets.UTF_8).length;
    }
}
