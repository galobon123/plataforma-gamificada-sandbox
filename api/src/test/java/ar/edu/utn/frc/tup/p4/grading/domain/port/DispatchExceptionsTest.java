package ar.edu.utn.frc.tup.p4.grading.domain.port;

import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

/** The two failure kinds of a dispatch are unrelated siblings. */
class DispatchExceptionsTest {

    private static final String MESSAGE = "ci unavailable";

    @Test
    void transientKeepsMessageAndCause() {
        final Throwable cause = new IllegalStateException("boom");
        final TransientDispatchException e =
                new TransientDispatchException(MESSAGE, cause);

        assertEquals(MESSAGE, e.getMessage());
        assertSame(cause, e.getCause());
        assertEquals(MESSAGE, new TransientDispatchException(MESSAGE).getMessage());
    }

    @Test
    void permanentKeepsMessageAndCause() {
        final Throwable cause = new IllegalStateException("boom");
        final PermanentDispatchException e =
                new PermanentDispatchException(MESSAGE, cause);

        assertEquals(MESSAGE, e.getMessage());
        assertSame(cause, e.getCause());
        assertEquals(MESSAGE, new PermanentDispatchException(MESSAGE).getMessage());
    }

    @Test
    void inProgressIsATransientFailureThatKeepsMessageAndCause() {
        final Throwable cause = new IllegalStateException("boom");
        final DispatchInProgressException e = new DispatchInProgressException(MESSAGE, cause);

        assertInstanceOf(TransientDispatchException.class, e);
        assertEquals(MESSAGE, e.getMessage());
        assertSame(cause, e.getCause());
        assertEquals(MESSAGE, new DispatchInProgressException(MESSAGE).getMessage());
        assertFalse(PermanentDispatchException.class.isAssignableFrom(DispatchInProgressException.class));
        assertNull(e.getWaitDuration());

        final Duration wait = Duration.ofMinutes(5);
        final DispatchInProgressException withWait = new DispatchInProgressException(MESSAGE, wait);
        assertEquals(wait, withWait.getWaitDuration());

        final DispatchInProgressException withCauseAndWait = new DispatchInProgressException(MESSAGE, cause, wait);
        assertEquals(wait, withCauseAndWait.getWaitDuration());
        assertSame(cause, withCauseAndWait.getCause());
    }

    @Test
    void bothAreRuntimeExceptionsButNotRelatedToEachOther() {
        assertInstanceOf(RuntimeException.class, new TransientDispatchException(MESSAGE));
        assertInstanceOf(RuntimeException.class, new PermanentDispatchException(MESSAGE));
        assertFalse(TransientDispatchException.class
                .isAssignableFrom(PermanentDispatchException.class));
        assertFalse(PermanentDispatchException.class
                .isAssignableFrom(TransientDispatchException.class));
    }
}
