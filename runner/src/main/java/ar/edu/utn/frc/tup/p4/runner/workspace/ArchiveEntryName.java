package ar.edu.utn.frc.tup.p4.runner.workspace;

import java.nio.charset.StandardCharsets;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;

/**
 * Judges the name of an archive entry and turns it into a path relative to the working directory.
 *
 * <p>The checks are the ones of the current supervisor plus the escapes of a path: an empty name, a NUL or a control
 * character, an empty segment ({@code //}), a name or a depth over the limits, an absolute path and any {@code ..}
 * element are refused. A {@code ./} prefix, which {@code tar -C dir .} writes, is normalized away.
 */
@SuppressWarnings("PMD.CommentSize")
final class ArchiveEntryName {

    /** Name of the parent directory in a path: an entry that has it can climb out of the target. */
    private static final String PARENT = "..";

    private ArchiveEntryName() {
    }

    /**
     * The supervisor measures a name in bytes and without the trailing slash of a directory, so both refuse the same
     * archives.
     *
     * @param name name of the entry as it is in the archive
     * @return its length in bytes, as UTF-8
     */
    private static int lengthInBytes(String name) {
        String measured = name.endsWith("/") ? name.substring(0, name.length() - 1) : name;
        return measured.getBytes(StandardCharsets.UTF_8).length;
    }

    /**
     * Validates a name and normalizes it.
     *
     * @param name   name of the entry as it is in the archive
     * @param limits bounds on the length and the depth of a name
     * @return the path relative to the working directory, empty for the root of the archive
     * @throws UnsafeArchiveException if the name breaks the policy
     */
    static Path relative(String name, TarLimits limits) throws UnsafeArchiveException {
        if (name.isBlank() || name.indexOf('\0') >= 0) {
            throw new UnsafeArchiveException("an entry has an empty name or a NUL character");
        }
        if (lengthInBytes(name) > limits.maxPathLength()) {
            throw UnsafeArchiveException.forEntry(name, "is longer than " + limits.maxPathLength() + " bytes");
        }
        if (name.chars().anyMatch(Character::isISOControl)) {
            throw UnsafeArchiveException.forEntry(name, "has a control character");
        }
        if (name.contains("//")) {
            throw UnsafeArchiveException.forEntry(name, "has an empty path segment");
        }
        Path relative;
        try {
            relative = Path.of(name);
        } catch (InvalidPathException e) {
            throw new UnsafeArchiveException("entry '" + name + "' is not a valid path", e);
        }
        if (name.startsWith("/") || relative.getRoot() != null) {
            throw UnsafeArchiveException.forEntry(name, "is an absolute path");
        }
        for (Path element : relative) {
            if (PARENT.equals(element.toString())) {
                throw UnsafeArchiveException.forEntry(name, "climbs out of the target with '..'");
            }
        }
        Path normalized = relative.normalize();
        if (!normalized.toString().isEmpty() && normalized.getNameCount() > limits.maxDepth()) {
            throw UnsafeArchiveException.forEntry(name, "is deeper than " + limits.maxDepth() + " levels");
        }
        return normalized;
    }
}
