package test;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import solution.Solution;

final class SolutionTest {

    @Test
    @DisplayName("Debe agotar el reloj de pared de respaldo (30s) sin consumir CPU")
    void shouldExceedWallClockLimit() {
        final Solution solution = new Solution();
        solution.execute();
    }
}
