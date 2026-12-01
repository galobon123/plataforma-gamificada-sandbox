package ar.edu.utn.frc.tup.p4.runner.limits;

/**
 * Result of checking a limit.
 */
public interface LimitVerificationResult {
    /** The limit is finite and not looser than expected. */
    record Applied() implements LimitVerificationResult {
    }

    /** The limit is unlimited, or looser than expected.
     * @param message why it is not applied
     */
    record NotApplied(String message) implements LimitVerificationResult {
    }

    /** The limit could not be determined.
     * @param message why it is unknown
     */
    record Unknown(String message) implements LimitVerificationResult {
    }
}
