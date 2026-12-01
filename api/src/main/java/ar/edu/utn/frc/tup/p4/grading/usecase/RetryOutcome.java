package ar.edu.utn.frc.tup.p4.grading.usecase;

import java.time.Duration;

/**
 * What the backoff policy decides for a transient failure (HU-1.2-T4):
 * retry after a delay, or give up the download.
 */
public sealed interface RetryOutcome {

    /** @param delay how long to wait before the next attempt */
    record Wait(Duration delay) implements RetryOutcome {
    }

    /** @param reason the failure detail kept for diagnostics */
    record GiveUp(String reason) implements RetryOutcome {
    }
}
