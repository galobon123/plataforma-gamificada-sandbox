package ar.edu.utn.frc.tup.p4.grading.usecase;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import org.apache.commons.compress.archivers.tar.TarArchiveEntry;
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream;
import org.apache.commons.compress.archivers.tar.TarConstants;
import org.apache.commons.compress.compressors.gzip.GzipCompressorOutputStream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Shapes of the tarball that {@code TarballEntryReaderTest} does not cover: root prefixes, entries at the archive
 * root, the exact size limit, empty entries, directories and a truncated gzip stream.
 */
class TarballEntryReaderBoundaryTest {

    private static final int DEFAULT_LIMIT = 4096;
    private static final String ROOT_PREFIX = "org-repo-123/";
    private static final String TARGET_FILE = "config/grading.yml";
    private static final String VALID_CONTENT = "schemaVersion: 1\nprofile: java21-junit";

    private static byte[] buildTarGz(final Map<String, byte[]> files, final Map<String, Byte> specialTypes) {
        final ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (TarArchiveOutputStream tar = new TarArchiveOutputStream(new GzipCompressorOutputStream(out))) {
            tar.setLongFileMode(TarArchiveOutputStream.LONGFILE_POSIX);
            tar.setBigNumberMode(TarArchiveOutputStream.BIGNUMBER_POSIX);

            if (specialTypes != null) {
                for (final Map.Entry<String, Byte> special : specialTypes.entrySet()) {
                    final TarArchiveEntry header = new TarArchiveEntry(special.getKey(), special.getValue());
                    tar.putArchiveEntry(header);
                    tar.closeArchiveEntry();
                }
            }

            if (files != null) {
                for (final Map.Entry<String, byte[]> entry : files.entrySet()) {
                    final TarArchiveEntry header = new TarArchiveEntry(entry.getKey());
                    header.setSize(entry.getValue().length);
                    tar.putArchiveEntry(header);
                    tar.write(entry.getValue());
                    tar.closeArchiveEntry();
                }
            }
            tar.finish();
        } catch (final IOException ex) {
            throw new IllegalStateException("Failed to build test tar.gz", ex);
        }
        return out.toByteArray();
    }

    private static byte[] singleFileTarGz(final String pathInTar, final String content) {
        final Map<String, byte[]> entries = new LinkedHashMap<>();
        entries.put(pathInTar, content.getBytes(StandardCharsets.UTF_8));
        return buildTarGz(entries, null);
    }

    @Nested
    @DisplayName("Root prefix stripping and entries at the archive root")
    class RootPrefixHandling {

        @Test
        @DisplayName("Root prefix stripping handles various GitHub repo directory names")
        void handlesVariousRootPrefixes() {
            final String customRoot = "usuario-demo-tpi-grading-pipeline-4a8df7a/";
            final byte[] tarGz = singleFileTarGz(customRoot + TARGET_FILE, VALID_CONTENT);

            final byte[] result = TarballEntryReader.read(tarGz, TARGET_FILE, DEFAULT_LIMIT);
            assertThat(new String(result, StandardCharsets.UTF_8)).isEqualTo(VALID_CONTENT);
        }

        @Test
        @DisplayName("Entry directly at archive root without subfolder is ignored when looking for relative path")
        void entryAtArchiveRootIgnoredForRelativeSearch() {
            final byte[] tarGz = singleFileTarGz("grading.yml", VALID_CONTENT);

            assertThatThrownBy(() -> TarballEntryReader.read(tarGz, "grading.yml", DEFAULT_LIMIT))
                    .isInstanceOf(TarballEntryException.class)
                    .hasMessageContaining("Entry not found in tarball: grading.yml");
        }
    }

    @Nested
    @DisplayName("Archive and entry boundary sizes")
    class EntryAndArchiveBoundaries {

        @Test
        @DisplayName("Entry exactly matching maxBytes limit is accepted")
        void entryExactlyAtMaxBytesLimitAccepted() {
            final byte[] exactPayload = "x".repeat(100).getBytes(StandardCharsets.UTF_8);
            final Map<String, byte[]> files = Map.of(ROOT_PREFIX + TARGET_FILE, exactPayload);
            final byte[] tarGz = buildTarGz(files, null);

            final byte[] result = TarballEntryReader.read(tarGz, TARGET_FILE, 100);
            assertThat(result).hasSize(100);
        }

        @Test
        @DisplayName("Empty (0-byte) entry is accepted when size limit is >= 0")
        void emptyZeroByteEntryAccepted() {
            final Map<String, byte[]> files = Map.of(ROOT_PREFIX + TARGET_FILE, new byte[0]);
            final byte[] tarGz = buildTarGz(files, null);

            final byte[] result = TarballEntryReader.read(tarGz, TARGET_FILE, 0);
            assertThat(result).isEmpty();
        }

        @Test
        @DisplayName("Zero maxBytes limit rejects any non-empty entry")
        void zeroMaxBytesLimitRejectsNonEmptyEntry() {
            final byte[] tarGz = singleFileTarGz(ROOT_PREFIX + TARGET_FILE, "a");

            assertThatThrownBy(() -> TarballEntryReader.read(tarGz, TARGET_FILE, 0))
                    .isInstanceOf(TarballEntryException.class)
                    .hasMessageContaining("exceeds 0 bytes");
        }

        @Test
        @DisplayName("Skipped entries that inflate past maxTotalBytes abort the read")
        void totalDecompressedBytesOverLimitRejected() {
            final Map<String, byte[]> files = new LinkedHashMap<>();
            files.put(ROOT_PREFIX + "big.bin", new byte[8192]);
            files.put(ROOT_PREFIX + TARGET_FILE, VALID_CONTENT.getBytes(StandardCharsets.UTF_8));
            final byte[] tarGz = buildTarGz(files, null);

            assertThatThrownBy(() -> TarballEntryReader.read(tarGz, TARGET_FILE, DEFAULT_LIMIT, 4096))
                    .isInstanceOf(TarballEntryException.class)
                    .hasMessageContaining("Tarball exceeds 4096 decompressed bytes");
        }

        @Test
        @DisplayName("The same archive is accepted when maxTotalBytes covers everything that is skipped")
        void totalDecompressedBytesWithinLimitAccepted() {
            final Map<String, byte[]> files = new LinkedHashMap<>();
            files.put(ROOT_PREFIX + "big.bin", new byte[8192]);
            files.put(ROOT_PREFIX + TARGET_FILE, VALID_CONTENT.getBytes(StandardCharsets.UTF_8));
            final byte[] tarGz = buildTarGz(files, null);

            final byte[] result = TarballEntryReader.read(tarGz, TARGET_FILE, DEFAULT_LIMIT, 65536);
            assertThat(new String(result, StandardCharsets.UTF_8)).isEqualTo(VALID_CONTENT);
        }
    }

    @Nested
    @DisplayName("Non-regular entry types and multiple entries")
    class SpecialEntryTypesAndOrdering {

        @Test
        @DisplayName("Directory entry matching target path is ignored and does not match as regular file")
        void directoryMatchingPathIgnored() {
            // commons-compress ends every directory name with '/', so the entry only equals the searched path
            // when that path ends with '/' too; without the isDirectory() guard it would be returned as an empty file
            final Map<String, Byte> special = Map.of(ROOT_PREFIX + "config/", TarConstants.LF_DIR);
            final byte[] tarGz = buildTarGz(null, special);

            assertThatThrownBy(() -> TarballEntryReader.read(tarGz, "config/", DEFAULT_LIMIT))
                    .isInstanceOf(TarballEntryException.class)
                    .hasMessageContaining("Entry not found in tarball: config/");
        }

        @Test
        @DisplayName("Directory preceding target file does not interfere with reading target")
        void directoryPrecedingFileAccepted() {
            final Map<String, Byte> special = new LinkedHashMap<>();
            // the directory entry is written before the file, so the reader has to walk past it
            special.put(ROOT_PREFIX + "config/", TarConstants.LF_DIR);

            final Map<String, byte[]> files = new LinkedHashMap<>();
            files.put(ROOT_PREFIX + TARGET_FILE, VALID_CONTENT.getBytes(StandardCharsets.UTF_8));

            final byte[] tarGz = buildTarGz(files, special);

            final byte[] result = TarballEntryReader.read(tarGz, TARGET_FILE, DEFAULT_LIMIT);
            assertThat(new String(result, StandardCharsets.UTF_8)).isEqualTo(VALID_CONTENT);
        }

        @Test
        @DisplayName("First matching non-directory entry is returned when multiple entries exist")
        void multipleEntriesFindsExactTarget() {
            final Map<String, byte[]> files = new LinkedHashMap<>();
            files.put(ROOT_PREFIX + "README.md", "# Title".getBytes(StandardCharsets.UTF_8));
            files.put(ROOT_PREFIX + "src/Main.java", "class Main {}".getBytes(StandardCharsets.UTF_8));
            files.put(ROOT_PREFIX + TARGET_FILE, VALID_CONTENT.getBytes(StandardCharsets.UTF_8));
            files.put(ROOT_PREFIX + "other/test.txt", "123".getBytes(StandardCharsets.UTF_8));

            final byte[] tarGz = buildTarGz(files, null);

            final byte[] result = TarballEntryReader.read(tarGz, TARGET_FILE, DEFAULT_LIMIT);
            assertThat(new String(result, StandardCharsets.UTF_8)).isEqualTo(VALID_CONTENT);
        }
    }

    @Nested
    @DisplayName("Malformed, corrupt, and empty archive streams")
    class MalformedAndEmptyArchives {

        @Test
        @DisplayName("Archive truncated halfway through gzip stream throws TarballEntryException")
        void truncatedGzipStreamThrowsTarballEntryException() {
            final byte[] fullTarGz = singleFileTarGz(ROOT_PREFIX + TARGET_FILE, VALID_CONTENT);
            final byte[] truncated = Arrays.copyOf(fullTarGz, fullTarGz.length / 2);

            assertThatThrownBy(() -> TarballEntryReader.read(truncated, TARGET_FILE, DEFAULT_LIMIT))
                    .isInstanceOf(TarballEntryException.class)
                    .hasMessageContaining("Tarball could not be read as a .tar.gz");
        }

    }
}
