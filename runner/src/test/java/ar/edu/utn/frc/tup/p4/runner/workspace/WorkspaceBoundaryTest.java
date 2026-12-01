package ar.edu.utn.frc.tup.p4.runner.workspace;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class WorkspaceBoundaryTest {

    @Test
    void emptyHiddenFilesListProducesEmptyRemovedList(@TempDir Path work) throws IOException {
        assertThat(HiddenTestSources.remove(work, List.of())).isEmpty();
    }

    @Test
    void duplicateReferencesInListHandledSafely(@TempDir Path work) throws IOException {
        Path file = work.resolve("Test.java");
        Files.writeString(file, "class Test {}");

        List<Path> removed = HiddenTestSources.remove(work, List.of(
                Path.of("Test.java"),
                Path.of("Test.java"),
                Path.of("Test.java")
        ));
        assertThat(removed).containsExactly(Path.of("Test.java"));
        assertThat(file).doesNotExist();
    }

    @ParameterizedTest
    @ValueSource(strings = {"..", "../other", "sub/../../escaped.java", "a/b/../../../root.java", ".", ""})
    void pathsEscapingOrReferringToTheRootAreRejected(String hostile, @TempDir Path work) {
        assertThatThrownBy(() -> HiddenTestSources.remove(work, List.of(Path.of(hostile))))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("leaves the working directory");
    }
}
