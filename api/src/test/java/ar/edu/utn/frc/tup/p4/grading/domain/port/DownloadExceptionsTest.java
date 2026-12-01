package ar.edu.utn.frc.tup.p4.grading.domain.port;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

/** The two failure kinds of a download are unrelated siblings. */
class DownloadExceptionsTest {

    private static final String MESSAGE = "github unavailable";

    @Test
    void transientKeepsMessageAndCause() {
        final Throwable cause = new IllegalStateException("boom");
        final TransientDownloadException e =
                new TransientDownloadException(MESSAGE, cause);

        assertEquals(MESSAGE, e.getMessage());
        assertSame(cause, e.getCause());
        assertEquals(MESSAGE, new TransientDownloadException(MESSAGE).getMessage());
    }

    @Test
    void permanentKeepsMessageAndCause() {
        final Throwable cause = new IllegalStateException("boom");
        final PermanentDownloadException e =
                new PermanentDownloadException(MESSAGE, cause);

        assertEquals(MESSAGE, e.getMessage());
        assertSame(cause, e.getCause());
        assertEquals(MESSAGE, new PermanentDownloadException(MESSAGE).getMessage());
    }

    @Test
    void bothAreRuntimeExceptionsButNotRelatedToEachOther() {
        assertInstanceOf(RuntimeException.class, new TransientDownloadException(MESSAGE));
        assertInstanceOf(RuntimeException.class, new PermanentDownloadException(MESSAGE));
        assertFalse(TransientDownloadException.class
                .isAssignableFrom(PermanentDownloadException.class));
        assertFalse(PermanentDownloadException.class
                .isAssignableFrom(TransientDownloadException.class));
    }

    @Test
    void transientExposesTheHttpStatusAndTheSuggestedWait() {
        final TransientDownloadException e =
                new TransientDownloadException(MESSAGE, 429, 5L);

        assertEquals(429, e.getHttpStatusCode());
        assertEquals(5L, e.getRetryAfterSeconds());
        assertEquals(MESSAGE, e.getMessage());
    }

    @Test
    void transientWithoutMetadataDefaultsToNoStatusAndNoWait() {
        final TransientDownloadException e = new TransientDownloadException(MESSAGE);

        assertEquals(0, e.getHttpStatusCode());
        assertNull(e.getRetryAfterSeconds());
    }
}
