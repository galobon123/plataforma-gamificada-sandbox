package solution;

/**
 * Solución que duerme el hilo principal durante 60 segundos sin consumir procesador (CA2).
 */
public final class Solution {

    /**
     * Constructor explícito para cumplir reglas de calidad de código.
     */
    public Solution() {
        // Constructor por defecto
    }

    /**
     * Pone el hilo actual en espera inactiva durante 60 segundos.
     */
    public void execute() {
        try {
            Thread.sleep(60_000L);
        } catch (final InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
