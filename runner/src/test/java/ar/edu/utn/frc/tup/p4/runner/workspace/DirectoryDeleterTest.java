package ar.edu.utn.frc.tup.p4.runner.workspace;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermission;
import java.util.Set;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class DirectoryDeleterTest {

    @Test
    void deletesDirectoryTreeRecursively(@TempDir Path temp) throws IOException {
        Path dir = Files.createDirectory(temp.resolve("dir"));
        Path sub = Files.createDirectory(dir.resolve("sub"));
        Files.writeString(sub.resolve("file.txt"), "hello");

        DirectoryDeleter.deleteTree(dir);

        assertThat(dir).doesNotExist();
    }

    @Test
    void deletesDirectoryTreeWithRestrictedPermissionsSubdirectory(@TempDir Path temp) throws IOException {
        Path dir = Files.createDirectory(temp.resolve("dir"));
        Path sub = Files.createDirectory(dir.resolve("no_perms"));
        Path childFile = sub.resolve("child.txt");
        Files.writeString(childFile, "content");

        if (FileSystems.getDefault().supportedFileAttributeViews().contains("posix")) {
            Files.setPosixFilePermissions(sub, Set.of());
        } else {
            sub.toFile().setReadOnly();
        }

        DirectoryDeleter.deleteTree(dir);

        assertThat(dir).doesNotExist();
    }

    @Test
    void deletesSymlinksInsideDirectoryWithoutTouchingSymlinkTarget(@TempDir Path temp) throws IOException {
        Path dir = Files.createDirectory(temp.resolve("dir"));
        Path outside = Files.createDirectory(temp.resolve("outside"));
        Path outsideFile = Files.writeString(outside.resolve("victim.txt"), "survivor");

        try {
            Files.createSymbolicLink(dir.resolve("link_to_outside"), outside);
        } catch (UnsupportedOperationException | IOException e) {
            Assumptions.abort("symbolic links not supported: " + e.getMessage());
        }

        DirectoryDeleter.deleteTree(dir);

        assertThat(dir).doesNotExist();
        assertThat(outsideFile).hasContent("survivor");
    }
}
