package ar.edu.utn.frc.tup.p4.runner.output;

import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermission;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

/**
 * Prepares the output directory before a runner execution.
 *
 * <p>The agent must read only what this run wrote, so everything a previous run left (files, subdirectories and
 * symbolic links) is deleted. The deletion is recursive, so a mistake here is destructive and the call is bounded:
 * the output directory must be inside a base directory the caller names (or be that directory), its path cannot
 * contain {@code ..}, and no part of it below the base can be a symbolic link. A link is deleted as a link, never
 * followed.
 */
@SuppressWarnings("PMD.CommentSize")
public final class OutputDirectory {

    /** Name of the parent directory in a path: lexically it hides where the operating system really goes. */
    private static final String PARENT = "..";

    private OutputDirectory() {
    }

    /**
     * Prepares an empty output directory at the given path.
     *
     * <p>If the directory does not exist, it is created along with any missing parent directories. If it exists, all
     * of its contents are deleted and the directory is kept. The output may be the base itself. A link above the base
     * is the caller's choice and is accepted; a link at the output or between the base and the output is refused.
     *
     * @param allowedBase directory the output must be inside of, or equal to; never a filesystem root
     * @param outputDir   the path of the output directory to prepare
     * @return the normalized and absolute path of the prepared empty directory
     * @throws IllegalArgumentException if a path is null, contains {@code ..}, is a filesystem root, the output is
     *                                  outside the base, or the output or a part of its path below the base is a
     *                                  symbolic link
     * @throws IOException              if the output exists but is not a directory, or if something cannot be deleted:
     *                                  the run then fails instead of reading files of a previous run
     */
    public static Path prepareEmpty(Path allowedBase, Path outputDir) throws IOException {
        if (allowedBase == null || outputDir == null) {
            throw new IllegalArgumentException("The base and the output directory paths must not be null");
        }
        requireNoParentElement(allowedBase);
        requireNoParentElement(outputDir);

        Path base = allowedBase.toAbsolutePath().normalize();
        Path output = outputDir.toAbsolutePath().normalize();
        if (isRoot(base)) {
            throw new IllegalArgumentException("The base directory cannot be a filesystem root: " + allowedBase);
        }
        if (isRoot(output)) {
            throw new IllegalArgumentException("Output directory cannot be a filesystem root: " + outputDir);
        }
        if (!output.startsWith(base)) {
            throw new IllegalArgumentException(
                    "Output directory " + output + " is outside the allowed base " + base);
        }
        requireNoSymbolicLinkBelow(base, output);

        if (Files.exists(output, LinkOption.NOFOLLOW_LINKS)) {
            if (!Files.isDirectory(output, LinkOption.NOFOLLOW_LINKS)) {
                throw new IOException("Output directory path exists but is not a directory: " + outputDir);
            }
            cleanDirectoryContents(output);
        } else {
            Files.createDirectories(output);
        }
        return output;
    }

    private static boolean isRoot(Path path) {
        return path.getRoot() != null && path.getRoot().equals(path);
    }

    /**
     * A {@code ..} is resolved by the operating system through links, so the lexical path may be somewhere else.
     *
     * @param path the path to inspect
     * @throws IllegalArgumentException if the path has a {@code ..} element
     */
    private static void requireNoParentElement(Path path) {
        for (Path element : path) {
            if (PARENT.equals(element.toString())) {
                throw new IllegalArgumentException("A path must not contain '..': " + path);
            }
        }
    }

    private static void requireNoSymbolicLinkBelow(Path base, Path output) {
        Path current = base;
        for (Path element : base.relativize(output)) {
            if (element.toString().isEmpty()) {
                continue;
            }
            current = current.resolve(element);
            if (Files.isSymbolicLink(current)) {
                throw new IllegalArgumentException(current.equals(output)
                        ? "Output directory is a symbolic link and is refused: " + output
                        : "'" + current + "' is a symbolic link and the output directory is below it: " + output);
            }
        }
    }

    private static void cleanDirectoryContents(Path directory) throws IOException {
        deleteChildren(directory);
    }

    private static void deleteTree(Path dir) throws IOException {
        deleteChildren(dir);
        Files.delete(dir);
    }

    private static void deleteChildren(Path dir) throws IOException {
        makeOwnerWritableAndExecutable(dir);
        List<Path> children = new ArrayList<>();
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(dir)) {
            for (Path child : stream) {
                children.add(child);
            }
        }
        for (Path child : children) {
            if (Files.isDirectory(child, LinkOption.NOFOLLOW_LINKS)) {
                deleteTree(child);
            } else {
                makeWritable(child);
                Files.delete(child);
            }
        }
    }

    private static void makeOwnerWritableAndExecutable(Path path) {
        if (!FileSystems.getDefault().supportedFileAttributeViews().contains("posix")) {
            try {
                path.toFile().setReadable(true, true);
                path.toFile().setWritable(true, true);
                path.toFile().setExecutable(true, true);
            } catch (Exception ignored) {
                // best effort
            }
            return;
        }
        try {
            Set<PosixFilePermission> perms = Files.getPosixFilePermissions(path, LinkOption.NOFOLLOW_LINKS);
            Set<PosixFilePermission> updated = EnumSet.noneOf(PosixFilePermission.class);
            updated.addAll(perms);
            updated.add(PosixFilePermission.OWNER_READ);
            updated.add(PosixFilePermission.OWNER_WRITE);
            updated.add(PosixFilePermission.OWNER_EXECUTE);
            Files.setPosixFilePermissions(path, updated);
        } catch (Exception ignored) {
            // best effort
        }
    }

    private static void makeWritable(Path path) {
        if (!FileSystems.getDefault().supportedFileAttributeViews().contains("posix")) {
            try {
                path.toFile().setWritable(true, true);
            } catch (Exception ignored) {
                // best effort
            }
        }
    }
}
