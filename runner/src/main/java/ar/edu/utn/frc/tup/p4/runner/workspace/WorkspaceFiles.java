package ar.edu.utn.frc.tup.p4.runner.workspace;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;

/**
 * Writes into the working directory without ever following a link: a link planted by the student in the copy of its
 * project cannot redirect where a hidden test is written.
 */
@SuppressWarnings("PMD.CommentSize")
final class WorkspaceFiles {

    private WorkspaceFiles() {
    }

    /**
     * Creates a directory and its parents. Every part is guaranteed to be a real directory. If an element exists as a
     * symbolic link or regular file planted by the student, it is deleted and replaced by a directory.
     *
     * @param root     the working directory, as a real path
     * @param relative the directory, relative to the root; empty means the root itself
     * @throws IOException if a directory cannot be created
     */
    static void createDirectories(Path root, Path relative) throws IOException {
        Path current = root;
        for (Path element : relative) {
            current = current.resolve(element);
            if (Files.isSymbolicLink(current)) {
                Files.delete(current);
                Files.createDirectory(current);
            } else if (!Files.exists(current, LinkOption.NOFOLLOW_LINKS)) {
                Files.createDirectory(current);
            } else if (!Files.isDirectory(current, LinkOption.NOFOLLOW_LINKS)) {
                Files.delete(current);
                Files.createDirectory(current);
            } else {
                DirectoryDeleter.makeOwnerWritableAndExecutable(current);
            }
        }
    }

    /**
     * Writes a file, replacing whatever file, link, or directory tree is already there.
     *
     * @param root     the working directory, as a real path
     * @param relative the file, relative to the root
     * @param content  the bytes of the file
     * @throws IOException if the file cannot be written
     */
    static void writeFile(Path root, Path relative, InputStream content) throws IOException {
        Path parent = relative.getParent();
        if (parent != null) {
            createDirectories(root, parent);
        }
        Path destination = root.resolve(relative);
        if (destination.equals(root)) {
            throw new UnsafeArchiveException("the root directory cannot be replaced by a file");
        }
        if (Files.isSymbolicLink(destination)) {
            Files.delete(destination);
        } else if (Files.isDirectory(destination, LinkOption.NOFOLLOW_LINKS)) {
            DirectoryDeleter.deleteTree(destination);
        } else {
            Files.deleteIfExists(destination);
        }
        Files.copy(content, destination);
    }
}
