package ar.edu.utn.frc.tup.p4.grading.usecase;

import java.util.Objects;

/**
 * The attempt caps of a PENDING job, counted apart (issue #422), and the
 * patience for a job with no target (#545).
 *
 * @param download caps the tarball download attempts
 * @param dispatch caps the transient dispatch attempts
 * @param noTarget parks and finally fails a job with no pipeline target
 */
public record JobRetryPolicies(RetryPolicy download, RetryPolicy dispatch, NoTargetPolicy noTarget) {

    /** Rejects a missing policy. */
    public JobRetryPolicies {
        Objects.requireNonNull(download, "download");
        Objects.requireNonNull(dispatch, "dispatch");
        Objects.requireNonNull(noTarget, "noTarget");
    }

    /**
     * @param downloadPolicy caps the tarball download attempts
     * @param dispatchPolicy caps the transient dispatch attempts
     */
    public JobRetryPolicies(final RetryPolicy downloadPolicy, final RetryPolicy dispatchPolicy) {
        this(downloadPolicy, dispatchPolicy, NoTargetPolicy.DEFAULT);
    }
}
