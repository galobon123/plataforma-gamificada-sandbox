package solution;

/**
 * Solución que emite masivamente información a stdout y stderr (10 MiB a cada stream)
 * para validar la guarda de salida del supervisor (truncado a 64 KiB sin deadlock ni terminación por SIGPIPE).
 */
public final class Solution {

    private static final int FLOOD_BYTES = 10 * 1024 * 1024; // 10 MiB
    private static final int CHUNK_SIZE = 1024;

    public void flood() {
        final byte[] chunk = new byte[CHUNK_SIZE];
        for (int i = 0; i < CHUNK_SIZE - 1; i++) {
            chunk[i] = 'A';
        }
        chunk[CHUNK_SIZE - 1] = '\n';

        final int iterations = FLOOD_BYTES / CHUNK_SIZE;
        try {
            System.out.write("BEGIN-OUT\n".getBytes());
            System.err.write("BEGIN-ERR\n".getBytes());
            for (int i = 0; i < iterations; i++) {
                System.out.write(chunk);
                System.err.write(chunk);
            }
            System.out.flush();
            System.err.flush();
        } catch (final Exception ignored) {
            // El drenaje del supervisor no debe provocar fallo en el alumno
        }
    }
}
