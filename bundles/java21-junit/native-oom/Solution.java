package solution;

import java.lang.reflect.Field;
import sun.misc.Unsafe;

/**
 * Solución que agota memoria nativa fuera del heap utilizando Unsafe
 * para forzar la intervención del cgroup OOM killer del contenedor (SIGKILL 137).
 */
public final class Solution {

    /**
     * Constructor explícito.
     */
    public Solution() {
        // Default constructor
    }

    /**
     * Asigna continuamente bloques de memoria nativa y los inicializa para forzar páginas físicas.
     */
    public void execute() {
        try {
            final Field f = Unsafe.class.getDeclaredField("theUnsafe");
            f.setAccessible(true);
            final Unsafe unsafe = (Unsafe) f.get(null);
            while (true) {
                final long addr = unsafe.allocateMemory(8 * 1024 * 1024);
                unsafe.setMemory(addr, 8 * 1024 * 1024, (byte) 1);
            }
        } catch (final Exception e) {
            throw new RuntimeException("Error in native allocation", e);
        }
    }
}
