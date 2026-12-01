package ar.edu.utn.frc.tup.p4.executions.domain;

/**
 * Rejection reason codes for dry-run limit checks (HU-9.4 CA2).
 */
public enum DryRunRejectionCode {

    /**
     * The challenge reached its maximum dry-runs per window limit.
     */
    DRY_RUN_RATE_LIMITED,

    /**
     * The challenge already has a dry-run in flight.
     */
    DRY_RUN_IN_PROGRESS
}
