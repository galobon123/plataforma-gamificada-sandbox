package test;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import solution.Solution;

final class SolutionTest {

    @Test
    @DisplayName("Debe agotar el heap disponible y provocar terminación por falta de memoria")
    void shouldExhaustMemory() {
        final Solution solution = new Solution();
        solution.execute();
    }
}
