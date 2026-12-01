package solution;

/**
 * Solución que instala un shutdown hook que no coopera al recibir SIGTERM
 * y duerme el hilo principal sin consumir CPU.
 */
public final class Solution {

    /**
     * Constructor explícito.
     */
    public Solution() {
        // Default constructor
    }

    /**
     * Instala un hook colgado y duerme el proceso.
     */
    public void execute() {
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            try {
                // Hook que no coopera con SIGTERM para forzar escalada a SIGKILL
                Thread.sleep(120_000L);
            } catch (final InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }));
        try {
            Thread.sleep(60_000L);
        } catch (final InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
