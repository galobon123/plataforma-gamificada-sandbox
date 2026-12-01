package ar.edu.utn.frc.tup.p4.runner.workspace;

import java.nio.file.Path;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ArchiveEntryNameBoundaryTest {

    private static final TarLimits DEFAULT_LIMITS = new TarLimits(100, 10_000, 100_000, 256, 10);

    @Nested
    @DisplayName("Empty, blank, and NUL character names")
    class EmptyAndNulNames {

        @ParameterizedTest(name = "invalid empty/blank name: '{0}'")
        @ValueSource(strings = {"", "   ", "\t", "\n"})
        @DisplayName("Empty or whitespace-only names throw UnsafeArchiveException")
        void emptyOrBlankNameThrows(final String name) {
            assertThatThrownBy(() -> ArchiveEntryName.relative(name, DEFAULT_LIMITS))
                    .isInstanceOf(UnsafeArchiveException.class)
                    .hasMessageContaining("empty name or a NUL character");
        }

        @Test
        @DisplayName("Name containing NUL byte throws UnsafeArchiveException")
        void nulByteInNameThrows() {
            String nameWithNul = "folder/file\0evil.txt";
            assertThatThrownBy(() -> ArchiveEntryName.relative(nameWithNul, DEFAULT_LIMITS))
                    .isInstanceOf(UnsafeArchiveException.class)
                    .hasMessageContaining("empty name or a NUL character");
        }
    }

    @Nested
    @DisplayName("Normalization and dot prefixes")
    class NormalizationAndDotPrefix {

        @Test
        @DisplayName("Single dot '.' representing root of tar archive returns empty path")
        void singleDotReturnsEmptyPath() throws UnsafeArchiveException {
            Path path = ArchiveEntryName.relative(".", DEFAULT_LIMITS);
            assertThat(path.toString()).isEmpty();
        }
    }
}
