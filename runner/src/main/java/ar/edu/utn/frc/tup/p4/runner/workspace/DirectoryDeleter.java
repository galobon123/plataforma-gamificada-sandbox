package ar.edu.utn.frc.tup.p4.runner.workspace;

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
 * Deletes directory trees recursively without following symbolic links, restoring owner permissions before listing so
 * that student directories planted without permissions (mode 000 or 0555) can still be removed.
 */
@SuppressWarnings("PMD.CommentSize")
final class DirectoryDeleter {

    private DirectoryDeleter() {
    }

    static void deleteTree(Path dir) throws IOException {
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
        Files.delete(dir);
    }

    static void makeOwnerWritableAndExecutable(Path path) {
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
