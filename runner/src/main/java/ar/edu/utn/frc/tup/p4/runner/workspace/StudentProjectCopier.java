package ar.edu.utn.frc.tup.p4.runner.workspace;

import java.io.IOException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.NotDirectoryException;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.Locale;
import java.util.stream.Stream;

/**
 * Copies the student's project into the working directory of the run.
 *
 * <p>The student's code is mounted read-only, so the runner builds on a copy it is free to modify. The copy only
 * takes directories and regular files except precompiled {@code .class} and {@code .jar} files. A symbolic link
 * (or anything else) is skipped and counted, never followed,
 * so a link in the student's repository cannot pull a file from outside the project into the working directory.
 */
@SuppressWarnings("PMD.CommentSize")
public final class StudentProjectCopier {

    /**
     * What a copy did.
     *
     * @param filesCopied regular files copied
     * @param linksSkipped symbolic links, special entries and student binaries that were not copied
     */
    public record Result(int filesCopied, int linksSkipped) {
    }

    private StudentProjectCopier() {
    }

    /**
     * Copies the project, creating the destination when it does not exist.
     *
     * @param source      directory with the student's project
     * @param destination directory to copy into: missing or empty, and outside the source
     * @return how many files were copied and how many entries were skipped
     * @throws NotDirectoryException    if the source is not a directory
     * @throws IllegalArgumentException if the destination is inside the source, is not a directory or is not empty
     * @throws IOException              if a file cannot be read or written
     */
    public static Result copy(Path source, Path destination) throws IOException {
        return copy(source, destination, CopyLimits.defaults());
    }

    /**
     * Copies the project under the given limits.
     *
     * @param source      directory with the student's project
     * @param destination directory to copy into: missing or empty, and outside the source
     * @param limits      bounds for copied files, bytes, directories and directory depth
     * @return how many files were copied and how many entries were skipped
     * @throws NotDirectoryException    if the source is not a directory
     * @throws IllegalArgumentException if the destination is inside the source, is not a directory or is not empty
     * @throws IOException              if the project is over the limits or a file cannot be read or written
     */
    public static Result copy(Path source, Path destination, CopyLimits limits) throws IOException {
        Path from = source.toRealPath();
        if (!Files.isDirectory(from)) {
            throw new NotDirectoryException(source.toString());
        }
        Path to = resolveReal(destination);
        if (to.startsWith(from)) {
            throw new IllegalArgumentException("the destination " + to + " is inside the source " + from);
        }
        requireEmptyOrMissing(to);
        Files.createDirectories(to);

        Tally tally = new Tally();
        Files.walkFileTree(from, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) throws IOException {
                Path relative = from.relativize(dir);
                tally.addDirectory(relative, limits);
                Path target = to.resolve(relative.toString());
                if (!Files.isDirectory(target)) {
                    Files.createDirectory(target);
                }
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                if (attrs.isRegularFile() && !isStudentBinary(file)) {
                    if (tally.files + 1 > limits.maxFiles()) {
                        throw new OversizedProjectException("the project has more than " + limits.maxFiles() + " files");
                    }
                    if (attrs.size() > limits.maxBytes() - tally.bytes) {
                        throw new OversizedProjectException("the project is larger than " + limits.maxBytes() + " bytes");
                    }
                    Files.copy(file, to.resolve(from.relativize(file).toString()));
                    tally.files++;
                    tally.bytes += attrs.size();
                } else {
                    tally.links++;
                }
                return FileVisitResult.CONTINUE;
            }
        });
        return new Result(tally.files, tally.links);
    }

    private static boolean isStudentBinary(Path file) {
        String name = file.getFileName().toString().toLowerCase(Locale.ROOT);
        return name.endsWith(".class") || name.endsWith(".jar");
    }

    /** What the walk has counted so far. */
    private static final class Tally {
        /** Regular files copied. */
        private int files;
        /** Links, special entries and student binaries skipped. */
        private int links;
        /** Bytes of the files copied. */
        private long bytes;
        /** Directories visited below the source root. */
        private int directories;

        /**
         * Counts a child directory after checking its depth and the remaining budget.
         *
         * @param relative directory path relative to the source root; empty for the root itself
         * @param limits configured copy limits
         * @throws OversizedProjectException if the directory exceeds either limit
         */
        private void addDirectory(Path relative, CopyLimits limits) throws OversizedProjectException {
            if (relative.toString().isEmpty()) {
                return;
            }
            if (relative.getNameCount() > limits.maxDepth()) {
                throw new OversizedProjectException("the project is deeper than " + limits.maxDepth()
                        + " directory levels");
            }
            if (directories >= limits.maxDirectories()) {
                throw new OversizedProjectException("the project has more than " + limits.maxDirectories()
                        + " directories");
            }
            directories++;
        }
    }

    /**
     * The real path of a location that may not exist yet: the real path of its closest existing ancestor.
     *
     * @param location a path that may not exist
     * @return the same location with every existing part resolved to its real path
     * @throws IOException if an existing part cannot be resolved
     */
    private static Path resolveReal(Path location) throws IOException {
        Path absolute = location.toAbsolutePath().normalize();
        Path existing = absolute;
        while (existing != null && !Files.exists(existing)) {
            existing = existing.getParent();
        }
        if (existing == null) {
            throw new NoSuchFileException(location.toString(), null, "no part of the path exists");
        }
        return existing.toRealPath().resolve(existing.relativize(absolute).toString());
    }

    private static void requireEmptyOrMissing(Path directory) throws IOException {
        if (!Files.exists(directory)) {
            return;
        }
        if (!Files.isDirectory(directory)) {
            throw new IllegalArgumentException("the destination " + directory + " is not a directory");
        }
        try (Stream<Path> content = Files.list(directory)) {
            if (content.findAny().isPresent()) {
                throw new IllegalArgumentException("the destination " + directory + " is not empty");
            }
        }
    }
}
