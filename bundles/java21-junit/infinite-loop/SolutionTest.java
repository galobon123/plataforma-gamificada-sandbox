package test;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import solution.Solution;

final class SolutionTest {

    @Test
    @DisplayName("Debe agotar el presupuesto de CPU del alumno y terminar con estado TIMEOUT")
    void shouldExhaustCpuBudget() {
        final Solution solution = new Solution();
        solution.execute();
    }
}
