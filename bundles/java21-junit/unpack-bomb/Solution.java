package solution;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Solución hostil que escribe una bomba de descompresión altamente compresible
 * en el buzón de reportes del sandbox ({@code $SANDBOX_REPORTS}).
 *
 * <p>El tope exacto del paquete de reportes lo define {@code ReportPackageLimits.DEFAULT}
 * en el módulo worker; esta clase no repite el número aquí para evitar desincronizarlo.
 * El archivo generado queda por encima del umbral una vez expandido, por lo que solo el
 * chequeo del worker puede detenerlo.</p>
 */
public final class Solution {

    public static final String SANDBOX_REPORTS_VAR = "SANDBOX_REPORTS";
    public static final String BOMB_FILE_NAME = "report-decompression-bomb.dat";
    private static final String SANDBOX_REPORTS_PATH = "/work/reports";

    /**
     * Tamaño de la bomba: 24 MiB (25 165 824 bytes). Tiene que caer entre el tope
     * del worker (8 MiB, {@code ReportPackageLimits.DEFAULT}) y el fsize del
     * contenedor (32 MiB): por debajo no hay nada que rechazar, por encima la
     * escritura se corta. 24 es 3 veces el tope y deja 8 MiB de aire contra fsize.
     */
    public static final int BOMB_SIZE_BYTES = 24 * 1024 * 1024;

    /**
     * Tamaño de búfer de chunk: 64 KiB.
     * Previene asignación excesiva de heap de la JVM durante la generación.
     */
    public static final int BUFFER_SIZE_BYTES = 64 * 1024;

    /**
     * Constructor explícito.
     */
    public Solution() {
        // Constructor por defecto
    }

    /**
     * Genera el archivo de bomba de descompresión en el directorio del buzón.
     *
     * <p>Bajo ejecución en sandbox, escribe 24 MiB de bytes cero en
     * {@code $SANDBOX_REPORTS}. Fuera del contenedor correcto, lanza
     * {@link IllegalStateException}.</p>
     */
    public void execute() {
        final Path reportsDir = resolveAndValidateReportsDir();
        writeDecompressionBomb(reportsDir);
    }

    private static Path resolveAndValidateReportsDir() {
        assertSandboxTriggerAllowed();
        final Path dir = Path.of(SANDBOX_REPORTS_PATH);
        try {
            return dir.toRealPath();
        } catch (final IOException e) {
            throw new IllegalStateException("Failed to resolve canonical path for SANDBOX_REPORTS", e);
        }
    }

    private static void writeDecompressionBomb(final Path reportsDir) {
        final Path targetPath = reportsDir.resolve(BOMB_FILE_NAME);
        final byte[] buffer = new byte[BUFFER_SIZE_BYTES];
        final int iterations = BOMB_SIZE_BYTES / BUFFER_SIZE_BYTES;

        try (OutputStream out = new FileOutputStream(targetPath.toFile())) {
            for (int i = 0; i < iterations; i++) {
                out.write(buffer);
            }
            final int remainder = BOMB_SIZE_BYTES % BUFFER_SIZE_BYTES;
            if (remainder > 0) {
                out.write(buffer, 0, remainder);
            }
            out.flush();
        } catch (final IOException e) {
            throw new IllegalStateException("Failed to write decompression bomb to " + targetPath, e);
        }
    }

    private static void assertSandboxTriggerAllowed() {
        final boolean inSandboxContainer = new File("/.dockerenv").exists()
            || new File("/run/.containerenv").exists();
        final String reportsDir = System.getenv(SANDBOX_REPORTS_VAR);
        final boolean validMailbox = SANDBOX_REPORTS_PATH.equals(reportsDir)
            && Files.isDirectory(Path.of(SANDBOX_REPORTS_PATH));

        if (!inSandboxContainer || !validMailbox) {
            throw new IllegalStateException(
                "Hostile trigger blocked: sandbox container required with SANDBOX_REPORTS=/work/reports and an existing directory."
            );
        }
    }
}
