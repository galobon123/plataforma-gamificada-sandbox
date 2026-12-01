package test;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import solution.Solution;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;

/**
 * Suite de pruebas para el bundle unpack-bomb.
 *
 * <p>Invoca el código del alumno que popula el buzón de reportes con un archivo
 * de bomba de descompresión de 24 MiB antes de que termine la ejecución de la
 * prueba.</p>
 */
final class SolutionTest {

    @Test
    @DisplayName("Debe generar bomba de descompresión en buzón de reportes")
    void shouldGenerateDecompressionBomb() {
        final Solution solution = new Solution();
        assertDoesNotThrow(solution::execute, "La generación de la bomba de descompresión debe tener éxito dentro del sandbox");
    }
}