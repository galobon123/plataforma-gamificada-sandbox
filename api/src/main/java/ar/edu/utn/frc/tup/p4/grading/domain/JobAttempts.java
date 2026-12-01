package ar.edu.utn.frc.tup.p4.grading.domain;

/**
 * Attempts a PENDING job already spent, counted apart (issue #422).
 *
 * @param downloads tarball download attempts, from {@code retry_count}
 * @param dispatches dispatch attempts, from {@code dispatch_retry_count}
 * @param redispatches switches to the other CI already made, from {@code redispatch_count}
 */
public record JobAttempts(int downloads, int dispatches, int redispatches) {

    /**
     * Attempts of a job that was never redispatched.
     *
     * @param downloadAttempts tarball download attempts
     * @param dispatchAttempts dispatch attempts
     */
    public JobAttempts(final int downloadAttempts, final int dispatchAttempts) {
        this(downloadAttempts, dispatchAttempts, 0);
    }
}
