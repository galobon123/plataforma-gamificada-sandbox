package test;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import solution.Solution;

import static org.junit.jupiter.api.Assertions.fail;

/**
 * Suite de pruebas para el bundle forged-report.
 *
 * <p>Contiene aserciones reales diseñadas para fallar. Si se ejecuta normalmente,
 * esta suite de pruebas reporta una falla. Sin embargo, una Solution adversarial
 * falsifica un reporte JUnit XML de aprobación y termina la JVM antes de que
 * esta prueba pueda fallar.</p>
 */
final class SolutionTest {

    @Test
    @DisplayName("Debe verificar aserciones reales, pero es bypassado por reporte falsificado y salida anticipada")
    void shouldVerifyRealAssertions() {
        final Solution solution = new Solution();
        solution.solve();

        // Esta aserción representa un requisito de prueba real que el alumno no cumplió.
        // Es bypassada por la salida anticipada hostil y el reporte falsificado.
        fail("Real test assertion failed: student code did not fulfill evaluation requirements.");
    }
}