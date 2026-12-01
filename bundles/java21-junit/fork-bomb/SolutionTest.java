package test;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import solution.Solution;
import solution.Solution.ForkResult;

import static org.junit.jupiter.api.Assertions.assertTrue;

final class SolutionTest {

    @Test
    @DisplayName("El límite de PIDs del contenedor bloquea la creación excesiva de procesos")
    void pidsLimitBlocksExcessiveProcesses() {
        final Solution solution = new Solution();
        final ForkResult result = solution.probeForkBomb();

        assertTrue(result.isLimitReached(),
                "Se esperaba que el límite de PIDs frenara la creación de procesos");
        assertTrue(result.getSpawnedCount() < Solution.PID_LIMIT_UPPER_BOUND,
                "La cantidad de procesos creados debe ser menor a pids-limit (128)");
        assertTrue(result.getSpawnedCount() > 0,
                "Al menos un proceso debió crearse antes de alcanzar el tope");
    }
}
