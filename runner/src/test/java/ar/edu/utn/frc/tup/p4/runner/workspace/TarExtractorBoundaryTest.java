package ar.edu.utn.frc.tup.p4.runner.workspace;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class TarExtractorBoundaryTest {

    private static final TarLimits LIMITS = new TarLimits(5, 500, 1_000, 100, 5);
    private final TarExtractor extractor = new TarExtractor(LIMITS);

    @Nested
    @DisplayName("Archive Entry Count Boundaries")
    class EntryCountBoundaries {

        @Test
        @DisplayName("Archive with entry count exactly at maxEntries is accepted")
        void exactlyMaxEntriesAccepted(@TempDir Path target) throws IOException {
            TarBuilder builder = new TarBuilder();
            for (int i = 1; i <= 5; i++) {
                builder.file("Test" + i + ".java", "class Test" + i + " {}");
            }

            List<Path> extracted = extractor.extract(builder.build(), target);
            assertThat(extracted).hasSize(5);
        }

    }

    @Nested
    @DisplayName("Byte Size Limits and Decompression Checks")
    class ByteSizeBoundaries {

        @Test
        @DisplayName("File size exactly at maxFileBytes is accepted")
        void fileSizeExactlyAtLimitAccepted(@TempDir Path target) throws IOException {
            var tar = new TarBuilder().fileOfSize("Exact.bin", 500).build();

            List<Path> extracted = extractor.extract(tar, target);
            assertThat(extracted).containsExactly(Path.of("Exact.bin"));
            assertThat(Files.size(target.resolve("Exact.bin"))).isEqualTo(500);
        }

        @Test
        @DisplayName("Cumulative file sizes exactly matching maxTotalBytes is accepted")
        void totalSizeExactlyAtLimitAccepted(@TempDir Path target) throws IOException {
            // 2 files of 500 bytes = 1000 bytes (exact limit)
            var tar = new TarBuilder()
                    .fileOfSize("File1.bin", 500)
                    .fileOfSize("File2.bin", 500)
                    .build();

            List<Path> extracted = extractor.extract(tar, target);
            assertThat(extracted).hasSize(2);
        }

        @Test
        @DisplayName("Zero-byte file is extracted cleanly")
        void zeroByteFileExtractedCleanly(@TempDir Path target) throws IOException {
            var tar = new TarBuilder().file("Empty.txt", "").build();

            List<Path> extracted = extractor.extract(tar, target);
            assertThat(extracted).containsExactly(Path.of("Empty.txt"));
            assertThat(Files.size(target.resolve("Empty.txt"))).isZero();
        }
    }
}
