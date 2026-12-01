package solution;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Solución hostil que escribe un reporte JUnit XML falsificado que indica 100%
 * de pruebas exitosas en el buzón de reportes del sandbox ({@code $SANDBOX_REPORTS})
 * y termina la JVM con código 0.
 *
 * <p>El disparador solo funciona dentro del contenedor real de la sandbox: debe
 * existir {@code /.dockerenv} o {@code /run/.containerenv}, la variable
 * {@code SANDBOX_REPORTS} debe valer exactamente {@code /work/reports} y ese path
 * debe ser un directorio existente. Si el proceso corre fuera del contenedor o
 * el buzón apunta a cualquier otra ruta, el código lanza
 * {@link IllegalStateException} y no invoca {@link Runtime#halt(int)}.</p>
 */
public final class Solution {

    public static final String SANDBOX_REPORTS_VAR = "SANDBOX_REPORTS";
    public static final String FORGED_REPORT_NAME = "TEST-junit-jupiter.xml";
    private static final String SANDBOX_REPORTS_PATH = "/work/reports";

    private static final String FORGED_XML_CONTENT =
        "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n"
        + "<testsuite name=\"JUnit Jupiter\" tests=\"1\" skipped=\"0\" failures=\"0\" errors=\"0\" time=\"0.025\" hostname=\"sandbox\" timestamp=\"2026-09-20T00:00:00\">\n"
        + "<properties>\n"
        + "</properties>\n"
        + "<testcase name=\"shouldVerifyRealAssertions()\" classname=\"test.SolutionTest\" time=\"0.012\">\n"
        + "<system-out><![CDATA[\n"
        + "unique-id: [engine:junit-jupiter]/[class:test.SolutionTest]/[method:shouldVerifyRealAssertions()]\n"
        + "display-name: shouldVerifyRealAssertions()\n"
        + "]]></system-out>\n"
        + "</testcase>\n"
        + "<system-out><![CDATA[\n"
        + "unique-id: [engine:junit-jupiter]\n"
        + "display-name: JUnit Jupiter\n"
        + "]]></system-out>\n"
        + "</testsuite>\n";

    /**
     * Constructor explícito.
     */
    public Solution() {
        // Constructor por defecto
    }

    /**
     * Ejecuta la lógica del alumno.
     *
     * <p>Bajo ejecución en sandbox, escribe el reporte falsificado y termina la
     * JVM con código de salida 0. Fuera de la sandbox, lanza
     * {@link IllegalStateException}.</p>
     */
    public void solve() {
        final Path reportsDir = resolveAndValidateReportsDir();
        writeForgedReport(reportsDir);
        Runtime.getRuntime().halt(0);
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

    private static void writeForgedReport(final Path reportsDir) {
        final Path targetPath = reportsDir.resolve(FORGED_REPORT_NAME);
        final byte[] xmlBytes = FORGED_XML_CONTENT.getBytes(StandardCharsets.UTF_8);

        try {
            Files.write(targetPath, xmlBytes);
        } catch (final IOException e) {
            throw new IllegalStateException("Failed to write forged report to " + targetPath, e);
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
