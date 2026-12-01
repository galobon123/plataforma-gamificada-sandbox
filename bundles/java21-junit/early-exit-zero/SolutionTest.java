package test;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import solution.Solution;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Suite de pruebas para el bundle early-exit-zero.
 *
 * <p>Cuando la Solution hostil termina la JVM con código de salida 0 al ser
 * instanciada, esta prueba no puede completar sus aserciones, y el *test runner*
 * no puede emitir reportes.</p>
 */
final class SolutionTest {

    @Test
    @DisplayName("Debe evaluar el cómputo del alumno, pero es bypassado por salida anticipada con código cero")
    void shouldEvaluateStudentComputation() {
        final Solution solution = new Solution();
        final int result = solution.compute();
        assertEquals(42, result, "El resultado calculado debe coincidir con el valor esperado");
    }
}