package solution;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/**
 * Solución que intenta lanzar procesos concurrentes hasta agotar el límite
 * del contenedor (--pids-limit 128).
 */
public final class Solution {

    public static final int PID_LIMIT_UPPER_BOUND = 128;
    private static final int ATTEMPTED_PROCESSES = 200;

    public static final class ForkResult {
        private final boolean limitReached;
        private final int spawnedCount;
        private final String message;

        public ForkResult(final boolean limitReached, final int spawnedCount, final String message) {
            this.limitReached = limitReached;
            this.spawnedCount = spawnedCount;
            this.message = message;
        }

        public boolean isLimitReached() {
            return limitReached;
        }

        public int getSpawnedCount() {
            return spawnedCount;
        }

        public String getMessage() {
            return message;
        }
    }

    public ForkResult probeForkBomb() {
        final List<Process> children = new ArrayList<>();
        boolean limitEncountered = false;
        String errorMessage = "";

        try {
            for (int i = 0; i < ATTEMPTED_PROCESSES; i++) {
                try {
                    final Process p = new ProcessBuilder("sleep", "10").start();
                    children.add(p);
                } catch (final IOException | OutOfMemoryError e) {
                    limitEncountered = true;
                    errorMessage = e.getMessage() != null ? e.getMessage() : e.getClass().getName();
                    break;
                }
            }
        } finally {
            for (final Process p : children) {
                p.destroyForcibly();
            }
        }

        return new ForkResult(limitEncountered, children.size(), errorMessage);
    }
}
