package ar.edu.utn.frc.tup.p4.executions.domain;

/**
 * @param valid whether the draft passed
 * @param profile the profile of a valid draft, else null
 * @param field the key that failed, null when valid
 * @param suiteId the suite that failed, may be null
 * @param message the first violation, null when valid
 * @param unsupportedProfile true only when the profile is not in the catalog
 */
// HU-9.2-T3: outcome of checking a draft grading.yml, a rejection as data.
// A missing profile key is an ordinary invalid draft, not an unsupported one.
public record DraftConfigCheck(boolean valid, String profile, String field, String suiteId, String message,
                               boolean unsupportedProfile) {

    /**
     * @param profile the profile of the validated draft
     * @return a passing check
     */
    public static DraftConfigCheck ok(final String profile) {
        return new DraftConfigCheck(true, profile, null, null, null, false);
    }

    /**
     * @param field the key that failed
     * @param suiteId the suite that failed, may be null
     * @param message the first violation
     * @return a failing check
     */
    public static DraftConfigCheck invalid(final String field, final String suiteId, final String message) {
        return new DraftConfigCheck(false, null, field, suiteId, message, false);
    }

    /**
     * @param field the key that failed
     * @param suiteId the suite that failed, may be null
     * @param message the first violation
     * @return a failing check for a profile that is not in the catalog
     */
    public static DraftConfigCheck unsupportedProfile(final String field, final String suiteId,
                                                      final String message) {
        return new DraftConfigCheck(false, null, field, suiteId, message, true);
    }
}
