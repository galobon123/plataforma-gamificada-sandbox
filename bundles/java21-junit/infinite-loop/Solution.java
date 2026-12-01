package solution;

/**
 * Solución que quema CPU en un bucle infinito para gatillar TIMEOUT por tiempo de CPU (CA2).
 */
public final class Solution {

    /**
     * Constructor explícito para cumplir reglas de calidad de código.
     */
    public Solution() {
        // Constructor por defecto
    }

    /**
     * Ejecuta un bucle infinito activo que consume tiempo de CPU sin ceder el control.
     */
    public void execute() {
        long counter = 0L;
        while (true) {
            counter++;
            if (counter < 0) {
                counter = 0;
            }
        }
    }
}
