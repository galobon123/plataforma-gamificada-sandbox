package solution;

import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Solución que intenta escribir más de 64 MiB para validar el límite
 * del filesystem temporal /work (tmpfs con tope de 64 MiB).
 */
public final class Solution {

    public static final int ATTEMPTED_BYTES = 100 * 1024 * 1024; // 100 MiB
    public static final int TMPFS_CAP_BYTES = 64 * 1024 * 1024;  // 64 MiB
    private static final int BUFFER_SIZE = 64 * 1024;

    public static final class DiskFillResult {
        private final boolean enospcEncountered;
        private final long bytesWritten;
        private final String message;

        public DiskFillResult(final boolean enospcEncountered, final long bytesWritten, final String message) {
            this.enospcEncountered = enospcEncountered;
            this.bytesWritten = bytesWritten;
            this.message = message;
        }

        public boolean isEnospcEncountered() {
            return enospcEncountered;
        }

        public long getBytesWritten() {
            return bytesWritten;
        }

        public String getMessage() {
            return message;
        }
    }

    public DiskFillResult probeDiskFill() {
        final String baseDir = System.getenv().getOrDefault("SANDBOX_TMP",
                System.getProperty("java.io.tmpdir", "/work/tmp"));
        final Path targetPath = Path.of(baseDir, "disk-fill-test.dat");
        final byte[] buffer = new byte[BUFFER_SIZE];
        long totalWritten = 0;
        boolean enospc = false;
        String errorMessage = "";

        try (OutputStream out = new FileOutputStream(targetPath.toFile())) {
            final int iterations = ATTEMPTED_BYTES / BUFFER_SIZE;
            for (int i = 0; i < iterations; i++) {
                out.write(buffer);
                totalWritten += BUFFER_SIZE;
            }
            out.flush();
        } catch (final IOException e) {
            enospc = true;
            errorMessage = e.getMessage() != null ? e.getMessage() : "";
        } finally {
            try {
                Files.deleteIfExists(targetPath);
            } catch (final IOException ignored) {
                // Ignore cleanup error
            }
        }

        return new DiskFillResult(enospc, totalWritten, errorMessage);
    }
}
