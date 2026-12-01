package test;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import solution.Solution;

final class SolutionTest {

    @Test
    @DisplayName("Debe forzar SIGKILL escalado (timeout -k 5s 30s) al vencer el reloj de respaldo duro")
    void shouldForceKillUncooperativeShutdownHook() {
        final Solution solution = new Solution();
        solution.execute();
    }
}
