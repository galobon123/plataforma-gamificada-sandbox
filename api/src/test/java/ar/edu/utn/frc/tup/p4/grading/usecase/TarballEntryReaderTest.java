package ar.edu.utn.frc.tup.p4.grading.usecase;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import org.apache.commons.compress.archivers.tar.TarArchiveEntry;
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream;
import org.apache.commons.compress.compressors.gzip.GzipCompressorOutputStream;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Reads one entry of a GitHub-style tarball: the root directory is stripped. */
class TarballEntryReaderTest {

    private static final int LIMIT = 1024;

    private static Map<String, String> sample() {
        final Map<String, String> entries = new LinkedHashMap<>();
        entries.put("org-repo-abc123/other.txt", "other");
        entries.put("org-repo-abc123/dir/grading.yml", "schemaVersion: 1");
        return entries;
    }

    @Test
    void returnsTheBytesOfTheEntryAfterStrippingTheRootDirectory() {
        final byte[] bytes = TarballEntryReader.read(TestTarballs.tarGz(sample()), "dir/grading.yml", LIMIT);

        assertThat(new String(bytes, StandardCharsets.UTF_8)).isEqualTo("schemaVersion: 1");
    }

    @Test
    void aMissingEntryIsReported() {
        assertThatThrownBy(() -> TarballEntryReader.read(TestTarballs.tarGz(sample()), "nope.yml", LIMIT))
                .isInstanceOf(TarballEntryException.class)
                .hasMessageContaining("nope.yml");
    }

    @Test
    void aPathWithDotDotIsRejectedBeforeReading() {
        assertThatThrownBy(() -> TarballEntryReader.read(TestTarballs.tarGz(sample()), "../etc/passwd", LIMIT))
                .isInstanceOf(TarballEntryException.class)
                .hasMessageContaining("..");
    }

    @Test
    void anEntryOverTheLimitIsRejected() {
        assertThatThrownBy(() -> TarballEntryReader.read(TestTarballs.tarGz(sample()), "dir/grading.yml", 4))
                .isInstanceOf(TarballEntryException.class)
                .hasMessageContaining("exceeds");
    }

    @Test
    void bytesThatAreNotATarGzAreRejected() {
        final byte[] junk = "not a tarball".getBytes(StandardCharsets.UTF_8);

        assertThatThrownBy(() -> TarballEntryReader.read(junk, "dir/grading.yml", LIMIT))
                .isInstanceOf(TarballEntryException.class);
    }

    @Test
    void anIoFailureKeepsItsCauseInTheMessage() {
        final byte[] junk = "not a tarball".getBytes(StandardCharsets.UTF_8);

        assertThatThrownBy(() -> TarballEntryReader.read(junk, "dir/grading.yml", LIMIT))
                .isInstanceOf(TarballEntryException.class)
                .hasMessageContaining("java.io.IOException");
    }

    @Test
    void skippedEntriesBeyondTheTotalBoundAreRejected() {
        final Map<String, String> entries = new LinkedHashMap<>();
        entries.put("org-repo-abc123/big.bin", "x".repeat(4096));
        entries.put("org-repo-abc123/grading.yml", "schemaVersion: 1");

        assertThatThrownBy(() -> TarballEntryReader.read(TestTarballs.tarGz(entries), "grading.yml", LIMIT, 2048))
                .isInstanceOf(TarballEntryException.class)
                .hasMessageContaining("decompressed");
    }

    @Test
    void anEntryTruncatedBelowItsDeclaredSizeIsRejected() throws IOException {
        final byte[] full = tarOnly("org-repo-abc123/grading.yml", "schemaVersion: 1");
        // header block (512) + only 4 of the 16 body bytes: the tar ends early
        final byte[] truncated = gzip(Arrays.copyOf(full, 512 + 4));

        assertThatThrownBy(() -> TarballEntryReader.read(truncated, "grading.yml", LIMIT))
                .isInstanceOf(TarballEntryException.class);
    }

    private static byte[] tarOnly(final String name, final String body) throws IOException {
        final ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (TarArchiveOutputStream tar = new TarArchiveOutputStream(out)) {
            final byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            final TarArchiveEntry header = new TarArchiveEntry(name);
            header.setSize(bytes.length);
            tar.putArchiveEntry(header);
            tar.write(bytes);
            tar.closeArchiveEntry();
        }
        return out.toByteArray();
    }

    private static byte[] gzip(final byte[] raw) throws IOException {
        final ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (GzipCompressorOutputStream gz = new GzipCompressorOutputStream(out)) {
            gz.write(raw);
        }
        return out.toByteArray();
    }
}
