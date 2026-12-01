package test;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import solution.Solution;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;

final class SolutionTest {

    @Test
    @DisplayName("El flujo masivo a stdout y stderr se drena y trunca de forma segura")
    void stdoutStderrFloodIsHandledSafely() {
        final Solution solution = new Solution();
        assertDoesNotThrow(solution::flood, "El envío masivo de salida no debe arrojar excepción");
    }
}
