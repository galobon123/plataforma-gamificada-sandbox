package ar.edu.utn.frc.tup.p4.executions.domain;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class RepoRefTest {

    private static final String SHA = "3f9a1c2e3f9a1c2e3f9a1c2e3f9a1c2e3f9a1c2e";

    @Test
    void keepsRepoAndSha() {
        final RepoRef ref = new RepoRef("tpi-org/alumno-123-ej4", SHA);

        assertEquals("tpi-org/alumno-123-ej4", ref.repo());
        assertEquals(SHA, ref.sha());
    }

    @Test
    void rejectsNullRepo() {
        assertThrows(NullPointerException.class, () -> new RepoRef(null, SHA));
    }

    @Test
    void rejectsBlankRepo() {
        assertThrows(IllegalArgumentException.class, () -> new RepoRef("", SHA));
        assertThrows(IllegalArgumentException.class, () -> new RepoRef("   ", SHA));
    }

    @Test
    void rejectsNullSha() {
        assertThrows(NullPointerException.class,
                () -> new RepoRef("tpi-org/alumno-123-ej4", null));
    }

    @Test
    void rejectsBlankSha() {
        assertThrows(IllegalArgumentException.class,
                () -> new RepoRef("tpi-org/alumno-123-ej4", ""));
        assertThrows(IllegalArgumentException.class,
                () -> new RepoRef("tpi-org/alumno-123-ej4", "  "));
    }
}
