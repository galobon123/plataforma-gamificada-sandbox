package test;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import solution.Solution;

import static org.junit.jupiter.api.Assertions.assertEquals;

final class SolutionTest {

    @Test
    @DisplayName("Debe fallar al sumar enteros por lógica incorrecta")
    void testAdd() {
        Solution solution = new Solution();
        assertEquals(4, solution.add(2, 2));
    }
}
