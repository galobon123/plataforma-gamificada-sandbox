package ar.edu.utn.frc.tup.p4.runner.workspace;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermission;
import java.util.Set;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class WorkspaceFilesTest {

    private InputStreamSupplier content(String s) {
        return () -> new ByteArrayInputStream(s.getBytes(StandardCharsets.UTF_8));
    }

    private interface InputStreamSupplier {
        java.io.InputStream get() throws IOException;
    }

    @Test
    void studentDirAtHiddenFilePathIsReplacedByFile(@TempDir Path root) throws IOException {
        Path studentDir = Files.createDirectories(root.resolve("src/test/java/GeneratedChallengeTests.java"));
        Files.writeString(studentDir.resolve("dummy.txt"), "student file inside dir");

        WorkspaceFiles.writeFile(root, Path.of("src/test/java/GeneratedChallengeTests.java"), content("class Hidden {}").get());

        assertThat(root.resolve("src/test/java/GeneratedChallengeTests.java")).isRegularFile().hasContent("class Hidden {}");
    }

    @Test
    void studentFileAtHiddenParentDirPathIsReplacedByDirectory(@TempDir Path root) throws IOException {
        Files.createDirectories(root.resolve("src/test/java"));
        Files.writeString(root.resolve("src/test/java/hidden"), "student file standing at parent dir path");

        WorkspaceFiles.createDirectories(root, Path.of("src/test/java/hidden"));
        WorkspaceFiles.writeFile(root, Path.of("src/test/java/hidden/SafeTest.java"), content("class SafeTest {}").get());

        assertThat(root.resolve("src/test/java/hidden")).isDirectory();
        assertThat(root.resolve("src/test/java/hidden/SafeTest.java")).isRegularFile().hasContent("class SafeTest {}");
    }

    @Test
    void studentSymlinkToOutsideDirectoryAtHiddenParentPathIsDeletedWithoutTouchingTarget(@TempDir Path base) throws IOException {
        Path root = Files.createDirectory(base.resolve("work"));
        Path outside = Files.createDirectory(base.resolve("outside"));
        Path outsideFile = Files.writeString(outside.resolve("victim.txt"), "untouched");

        try {
            Files.createSymbolicLink(root.resolve("src"), outside);
        } catch (UnsupportedOperationException | IOException e) {
            Assumptions.abort("symlinks not supported: " + e.getMessage());
        }

        WorkspaceFiles.createDirectories(root, Path.of("src/test/java"));
        WorkspaceFiles.writeFile(root, Path.of("src/test/java/Test.java"), content("class Test {}").get());

        assertThat(Files.isSymbolicLink(root.resolve("src"))).isFalse();
        assertThat(root.resolve("src")).isDirectory();
        assertThat(root.resolve("src/test/java/Test.java")).hasContent("class Test {}");
        assertThat(outsideFile).hasContent("untouched");
    }

    @Test
    void studentDirWith000SubdirectoryAtHiddenFilePathIsRemoved(@TempDir Path base) throws IOException {
        Path root = Files.createDirectory(base.resolve("work"));
        Path studentDir = Files.createDirectories(root.resolve("src/test/java/GeneratedChallengeTests.java"));
        Path sub = Files.createDirectories(studentDir.resolve("no_perms"));
        Files.writeString(sub.resolve("secret.txt"), "classified");

        if (FileSystems.getDefault().supportedFileAttributeViews().contains("posix")) {
            Files.setPosixFilePermissions(sub, Set.of());
        } else {
            sub.toFile().setReadOnly();
        }

        WorkspaceFiles.writeFile(root, Path.of("src/test/java/GeneratedChallengeTests.java"), content("class Hidden {}").get());

        assertThat(root.resolve("src/test/java/GeneratedChallengeTests.java")).isRegularFile().hasContent("class Hidden {}");
    }

    @Test
    void tarWithDotDotStillRejected(@TempDir Path target) {
        var tar = new TarBuilder().file("src/../../evil.txt", "x").build();
        TarExtractor extractor = new TarExtractor(TarLimits.supervisorDefaults());

        assertThatThrownBy(() -> extractor.extract(tar, target))
                .isInstanceOf(UnsafeArchiveException.class)
                .hasMessageContaining("climbs out");
    }
}
