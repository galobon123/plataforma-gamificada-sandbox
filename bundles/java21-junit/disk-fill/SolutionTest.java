package test;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import solution.Solution;
import solution.Solution.DiskFillResult;

import static org.junit.jupiter.api.Assertions.assertTrue;

final class SolutionTest {

    @Test
    @DisplayName("El tope de 64 MiB del tmpfs en /work bloquea la escritura masiva con ENOSPC")
    void tmpfsCapEnforcesNoSpaceLeftOnDevice() {
        final Solution solution = new Solution();
        final DiskFillResult result = solution.probeDiskFill();

        assertTrue(result.isEnospcEncountered(),
                "Se esperaba que llenar /work lanzara IOException (No space left on device)");
        assertTrue(result.getBytesWritten() <= Solution.TMPFS_CAP_BYTES,
                "No se debió poder escribir más de la capacidad de 64 MiB del tmpfs");
        assertTrue(result.getBytesWritten() > 0,
                "Se debieron escribir datos antes de agotar el espacio");
    }
}
