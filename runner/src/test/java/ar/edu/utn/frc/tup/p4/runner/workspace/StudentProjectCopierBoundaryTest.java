package ar.edu.utn.frc.tup.p4.runner.workspace;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

class StudentProjectCopierBoundaryTest {

    @Nested
    @DisplayName("Source and destination filesystem topology checks")
    class PathTopologyChecks {

        @Test
        @DisplayName("Source pointing to a non-existent directory throws NoSuchFileException")
        void missingSourceThrows(@TempDir Path base) {
            Path nonExistent = base.resolve("missing-student-folder");
            Path destination = base.resolve("dest");

            assertThatThrownBy(() -> StudentProjectCopier.copy(nonExistent, destination))
                    .isInstanceOf(NoSuchFileException.class);
        }

        @Test
        @DisplayName("Destination pointing to an existing file instead of directory is rejected")
        void destinationExistingFileRejected(@TempDir Path base) throws IOException {
            Path source = Files.createDirectory(base.resolve("student"));
            Files.writeString(source.resolve("Code.java"), "class Code {}");

            Path destinationFile = Files.writeString(base.resolve("dest-file.txt"), "content");

            assertThatThrownBy(() -> StudentProjectCopier.copy(source, destinationFile))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("is not a directory");
        }
    }
}
