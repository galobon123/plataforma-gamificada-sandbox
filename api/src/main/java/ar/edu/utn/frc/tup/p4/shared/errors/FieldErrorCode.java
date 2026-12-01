package ar.edu.utn.frc.tup.p4.shared.errors;

/**
 * Codes of one invalid field, in the {@code errors[]} of a validation
 * problem (issue #287, rule 7). Kept apart from {@link ErrorCode}: they
 * describe a field, never a whole response, and travel in another property.
 */
public enum FieldErrorCode {

    /**
     * The field is missing, null or blank.
     */
    VALIDATION_REQUIRED,

    /**
     * The field is shorter than its {@code min}.
     */
    VALIDATION_TOO_SHORT,

    /**
     * The field is longer than its {@code max}.
     */
    VALIDATION_TOO_LONG,

    /**
     * The field does not match its expected format.
     */
    VALIDATION_INVALID_FORMAT,

    /**
     * The field breaks a constraint none of the other codes names.
     */
    VALIDATION_INVALID_VALUE
}
