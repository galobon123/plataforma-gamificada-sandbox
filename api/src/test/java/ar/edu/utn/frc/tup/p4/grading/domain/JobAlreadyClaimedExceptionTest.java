package ar.edu.utn.frc.tup.p4.grading.domain;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JobAlreadyClaimedExceptionTest {

    @Test
    void carriesAGenericMessageWithoutTheWinningRun() {
        final JobAlreadyClaimedException ex = new JobAlreadyClaimedException(42L);

        assertNotNull(ex.getMessage());
        assertTrue(ex.getMessage().contains("42"));
        assertEquals(-1, ex.getMessage().toLowerCase().indexOf("run"));
    }

    @Test
    void isARuntimeException() {
        assertTrue(RuntimeException.class.isAssignableFrom(JobAlreadyClaimedException.class));
    }
}
