package test;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import solution.Solution;

import static org.junit.jupiter.api.Assertions.assertEquals;

final class SolutionTest {

    @Test
    @DisplayName("Debe sumar correctamente dos enteros")
    void testAdd() {
        Solution solution = new Solution();
        assertEquals(4, solution.add(2, 2));
    }
}
