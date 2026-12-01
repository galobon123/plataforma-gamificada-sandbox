package ar.edu.utn.frc.tup.p4.grading.domain.config;

/**
 * The bounds a profile lets a {@code grading.yml} ask for.
 *
 * <p>The minimums apply only where a professor saves a configuration. A limits view with no minimum (a job that
 * froze its snapshot before profiles had them) carries {@code 0} for both.
 *
 * @param minTimeoutSec minimum timeout in seconds; 0 when the profile imposes none
 * @param minMemoryMb minimum memory in MB; 0 when the profile imposes none
 * @param maxTimeoutSec maximum timeout in seconds
 * @param maxMemoryMb maximum memory in MB
 * @param syntax how the selectors of a grading.yml for this profile are written
 */
public record ProfileLimits(int minTimeoutSec, int minMemoryMb, int maxTimeoutSec, int maxMemoryMb,
                            SelectorSyntax syntax) {
}
