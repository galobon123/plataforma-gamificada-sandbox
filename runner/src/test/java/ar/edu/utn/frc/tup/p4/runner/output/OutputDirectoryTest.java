package ar.edu.utn.frc.tup.p4.runner.output;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.Set;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * {@code prepareEmpty} deletes recursively, so most of these tests are about what it must refuse to touch.
 */
class OutputDirectoryTest {

    private static void link(Path link, Path target) throws IOException {
        try {
            Files.createSymbolicLink(link, target);
        } catch (UnsupportedOperationException | IOException e) {
            Assumptions.abort("Symbolic links not supported in this environment: " + e.getMessage());
        }
    }

    private static Path file(Path path, String content) throws IOException {
        Files.createDirectories(path.getParent());
        return Files.writeString(path, content);
    }

    @Test
    void prepareEmptyCreatesDirectoryAndParentsWhenMissing(@TempDir Path base) throws IOException {
        Path target = base.resolve("parent").resolve("child");

        Path result = OutputDirectory.prepareEmpty(base, target);

        assertThat(Files.isDirectory(result)).isTrue();
        assertThat(result).isEqualTo(target.toAbsolutePath().normalize());
    }

    @Test
    void prepareEmptyCleansExistingFilesAndSubdirectories(@TempDir Path base) throws IOException {
        Path output = Files.createDirectory(base.resolve("output"));
        file(output.resolve("file1.txt"), "hello");
        file(output.resolve("sub/file2.txt"), "world");

        Path result = OutputDirectory.prepareEmpty(base, output);

        assertThat(result).isDirectory();
        try (var stream = Files.list(result)) {
            assertThat(stream.findAny()).isEmpty();
        }
    }

    @Test
    void prepareEmptyCleansNestedSubdirectoriesAndFiles(@TempDir Path base) throws IOException {
        Path output = Files.createDirectory(base.resolve("output"));
        file(output.resolve("l1/l2/nested.txt"), "nested");

        OutputDirectory.prepareEmpty(base, output);

        try (var stream = Files.list(output)) {
            assertThat(stream.findAny()).isEmpty();
        }
    }

    @Test
    void prepareEmptyAcceptsTheBaseItselfAsTheOutput(@TempDir Path base) throws IOException {
        file(base.resolve("stale.txt"), "left by a previous run");

        Path result = OutputDirectory.prepareEmpty(base, base);

        assertThat(result).isEqualTo(base.toAbsolutePath().normalize());
        try (var stream = Files.list(base)) {
            assertThat(stream.findAny()).isEmpty();
        }
    }

    @Test
    void prepareEmptyDeletesSymlinkWithoutFollowingTarget(@TempDir Path base) throws IOException {
        Path externalFile = file(base.resolve("external/target.txt"), "external data");
        Path output = Files.createDirectory(base.resolve("output"));
        Path symlink = output.resolve("link.txt");
        link(symlink, externalFile);

        OutputDirectory.prepareEmpty(base, output);

        assertThat(Files.exists(symlink, LinkOption.NOFOLLOW_LINKS)).isFalse();
        assertThat(externalFile).hasContent("external data");
    }

    @Test
    void prepareEmptyDeletesADirectorySymlinkWithoutFollowingIt(@TempDir Path base) throws IOException {
        Path externalFile = file(base.resolve("external/keep.txt"), "must survive");
        Path output = Files.createDirectory(base.resolve("output"));
        Path link = output.resolve("linkToDir");
        link(link, externalFile.getParent());

        OutputDirectory.prepareEmpty(base, output);

        assertThat(Files.exists(link, LinkOption.NOFOLLOW_LINKS)).isFalse();
        assertThat(externalFile).hasContent("must survive");
    }

    @Test
    void prepareEmptyDeletesABrokenSymlink(@TempDir Path base) throws IOException {
        Path output = Files.createDirectory(base.resolve("output"));
        Path broken = output.resolve("dangling");
        link(broken, base.resolve("does-not-exist"));

        OutputDirectory.prepareEmpty(base, output);

        assertThat(Files.exists(broken, LinkOption.NOFOLLOW_LINKS)).isFalse();
    }

    @Test
    void prepareEmptyRefusesAnOutputPathThatIsASymlinkAndLeavesItsTargetAlone(@TempDir Path base)
            throws IOException {
        Path externalFile = file(base.resolve("external/keep.txt"), "must survive");
        Path outputLink = base.resolve("output");
        link(outputLink, externalFile.getParent());

        assertThatThrownBy(() -> OutputDirectory.prepareEmpty(base, outputLink))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("symbolic link");
        assertThat(externalFile).hasContent("must survive");
    }

    @Test
    void prepareEmptyRefusesAParentThatIsASymlinkBelowTheBase(@TempDir Path base) throws IOException {
        Path externalFile = file(base.resolve("external/keep.txt"), "must survive");
        Path parentLink = base.resolve("linked");
        link(parentLink, externalFile.getParent());

        assertThatThrownBy(() -> OutputDirectory.prepareEmpty(base, parentLink.resolve("out")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("symbolic link");
        assertThat(externalFile).hasContent("must survive");
        assertThat(externalFile.getParent().resolve("out")).doesNotExist();
    }

    @Test
    void prepareEmptyAcceptsABaseReachedThroughASymlinkAboveIt(@TempDir Path tempDir) throws IOException {
        Path real = Files.createDirectory(tempDir.resolve("real"));
        Path alias = tempDir.resolve("alias");
        link(alias, real);

        OutputDirectory.prepareEmpty(alias, alias.resolve("out"));

        assertThat(real.resolve("out")).isDirectory();
    }

    @Test
    void prepareEmptyRefusesADotDotThatLooksInsideTheBaseButIsNot(@TempDir Path base) throws IOException {
        Path externalFile = file(base.resolve("external/keep.txt"), "must survive");
        Path linked = base.resolve("linked");
        link(linked, externalFile.getParent().resolve("deeper").toAbsolutePath());
        file(base.resolve("precious.txt"), "the base must survive");

        // Lexically base/linked/.. is the base; the operating system resolves it to the parent of the link target.
        assertThatThrownBy(() -> OutputDirectory.prepareEmpty(base, linked.resolve("..")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("..");
        assertThat(base.resolve("precious.txt")).hasContent("the base must survive");
    }

    @Test
    void prepareEmptyRefusesADotDotEvenWhenItStaysInsideTheBase(@TempDir Path base) {
        assertThatThrownBy(() -> OutputDirectory.prepareEmpty(base, base.resolve("a").resolve("..").resolve("b")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("..");
    }

    @Test
    void prepareEmptyRefusesAnOutputOutsideTheBase(@TempDir Path tempDir) throws IOException {
        Path base = Files.createDirectory(tempDir.resolve("base"));
        Path sibling = file(tempDir.resolve("sibling/precious.txt"), "not ours").getParent();

        assertThatThrownBy(() -> OutputDirectory.prepareEmpty(base, sibling))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("outside");
        assertThat(sibling.resolve("precious.txt")).hasContent("not ours");
    }

    @Test
    void prepareEmptyRefusesTheParentOfTheBase(@TempDir Path tempDir) throws IOException {
        Path base = Files.createDirectory(tempDir.resolve("base"));
        file(tempDir.resolve("precious.txt"), "not ours");

        assertThatThrownBy(() -> OutputDirectory.prepareEmpty(base, tempDir))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("outside");
        assertThat(tempDir.resolve("precious.txt")).exists();
    }

    @Test
    void prepareEmptyThrowsIOExceptionWhenPathIsRegularFile(@TempDir Path base) throws IOException {
        Path regularFile = file(base.resolve("file.txt"), "content");

        assertThatThrownBy(() -> OutputDirectory.prepareEmpty(base, regularFile)).isInstanceOf(IOException.class);
    }

    @Test
    void prepareEmptyThrowsIllegalArgumentExceptionWhenAPathIsNull(@TempDir Path base) {
        assertThatThrownBy(() -> OutputDirectory.prepareEmpty(base, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> OutputDirectory.prepareEmpty(null, base))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void prepareEmptyRefusesAFileSystemRootAsOutputOrAsBase(@TempDir Path base) {
        Path root = Path.of("").toAbsolutePath().getRoot();

        assertThatThrownBy(() -> OutputDirectory.prepareEmpty(base, root))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> OutputDirectory.prepareEmpty(root, root))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("root");
    }

    @Test
    void prepareEmptyReturnsNormalizedAbsolutePath(@TempDir Path base) throws IOException {
        Path withDot = base.resolve(".").resolve("b");

        Path result = OutputDirectory.prepareEmpty(base, withDot);

        assertThat(result).isAbsolute();
        assertThat(result).isNormalized();
        assertThat(result).isEqualTo(base.resolve("b").toAbsolutePath().normalize());
    }

    @Test
    void prepareEmptyCleansDirectoryWithRestrictedPermissionsSubdirectory(@TempDir Path base) throws IOException {
        Path output = Files.createDirectory(base.resolve("output"));
        Path sub = Files.createDirectory(output.resolve("no_perms"));
        Path childFile = sub.resolve("child.txt");
        Files.writeString(childFile, "content");

        if (FileSystems.getDefault().supportedFileAttributeViews().contains("posix")) {
            Files.setPosixFilePermissions(sub, Set.of());
        } else {
            sub.toFile().setReadOnly();
        }

        Path result = OutputDirectory.prepareEmpty(base, output);

        assertThat(result).isDirectory();
        try (var stream = Files.list(result)) {
            assertThat(stream.findAny()).isEmpty();
        }
    }
}
