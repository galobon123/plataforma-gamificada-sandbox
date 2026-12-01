package ar.edu.utn.frc.tup.p4.shared.errors;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

/**
 * A {@link ProblemFactory} on a fixed clock, for the tests that build the
 * error handlers by hand.
 */
public final class TestProblems {

    /** The instant every problem of these tests is raised at; has millis on purpose. */
    public static final Instant NOW = Instant.parse("2026-10-12T15:04:05.678Z");

    /** {@link #NOW} as the body's {@code timestamp}: whole seconds, with zone. */
    public static final String TIMESTAMP = "2026-10-12T15:04:05Z";

    private TestProblems() {
    }

    /**
     * @return a factory whose problems are all raised at {@link #NOW}
     */
    public static ProblemFactory factory() {
        return new ProblemFactory(Clock.fixed(NOW, ZoneOffset.UTC));
    }
}
