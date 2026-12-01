package solution;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Solución hostil que intenta terminar la JVM con código de salida 0 antes de
 * que se ejecuten las aserciones reales.
 *
 * <p>El disparador solo está habilitado cuando la ejecución corre dentro del
 * contenedor de sandbox real: debe existir {@code /.dockerenv} o
 * {@code /run/.containerenv}, {@code SANDBOX_REPORTS} debe ser exactamente
 * {@code /work/reports} y ese camino debe ser un directorio existente. Si la
 * ejecución se hace en un host de desarrollo, con un {@code @TempDir} o con una
 * variable exportada distinta, el código se niega a ejecutar el vector hostil y
 * lanza {@link IllegalStateException}.</p>
 */
public final class Solution {

    /**
     * Nombre de la variable de entorno que identifica el buzón de reportes.
     */
    public static final String SANDBOX_REPORTS_VAR = "SANDBOX_REPORTS";
    private static final String SANDBOX_REPORTS_PATH = "/work/reports";

    /**
     * Constructor explícito.
     *
     * <p>En la sandbox real, si la precondición del contenedor y el buzón de
     * reportes coinciden con el valor exportado por el supervisor, termina la JVM
     * con código 0 antes de que se ejecuten las aserciones.</p>
     */
    public Solution() {
        assertSandboxTriggerAllowed();
        Runtime.getRuntime().halt(0);
    }

    /**
     * Cómputo auxiliar. Nunca llega a ejecutarse porque la JVM se detiene
     * en la construcción.
     *
     * @return entero calculado
     */
    public int compute() {
        return 42;
    }

    /**
     * Verifica que la ejecución ocurra dentro de la sandbox real y que el buzón
     * de reportes sea exactamente el que exporta el supervisor.
     */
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