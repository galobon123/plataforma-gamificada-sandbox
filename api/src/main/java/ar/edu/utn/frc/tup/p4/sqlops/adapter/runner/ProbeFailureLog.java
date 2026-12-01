package ar.edu.utn.frc.tup.p4.sqlops.adapter.runner;

import java.time.Duration;
import java.time.Instant;

/** Decides when a repeated canary failure is worth a WARN line: when its reason changes, and as a reminder
 * every {@link #REMINDER}; the same reason in between is demoted so a worker without Docker does not fill the log. */
final class ProbeFailureLog {
    /** Longest silence for an unchanged reason. */
    static final Duration REMINDER = Duration.ofMinutes(10);
    /** Reason of the last failure, empty after a success. */
    private String reason = "";
    /** When the reason was last written at WARN. */
    private Instant loggedAt = Instant.MIN;

    /** Creates a log that has seen no failure. */
    ProbeFailureLog() {
        recovered();
    }

    /** Records a failure.
     * @param why description of the failure
     * @param now current time
     * @return true when this occurrence must be logged at WARN
     */
    synchronized boolean shouldWarn(String why, Instant now) {
        boolean changed = !why.equals(reason);
        if (changed || !now.isBefore(loggedAt.plus(REMINDER))) {
            reason = why;
            loggedAt = now;
            return true;
        }
        return false;
    }

    /** Forgets the last failure so the next one is reported at once. */
    synchronized void recovered() {
        reason = "";
        loggedAt = Instant.MIN;
    }
}
