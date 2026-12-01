package solution;

import java.util.ArrayList;
import java.util.List;

/**
 * Solución que produce una fuga progresiva y rápida de memoria heap para gatillar MEMORY_LIMIT (CA3).
 */
public final class Solution {

    /**
     * Constructor explícito para cumplir reglas de calidad de código.
     */
    public Solution() {
        // Constructor por defecto
    }

    /**
     * Acumula arreglos de 1 MiB en memoria de manera continua hasta agotar el límite de heap.
     */
    public void execute() {
        final List<byte[]> memoryChunks = new ArrayList<>();
        final int chunkSize = 1024 * 1024; // 1 MiB
        while (true) {
            memoryChunks.add(new byte[chunkSize]);
        }
    }
}
