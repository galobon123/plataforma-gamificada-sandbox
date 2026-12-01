package ar.edu.utn.frc.tup.p4.grading.domain.config;

/**
 * Signals an error during parsing or schema validation of a grading.yml file.
 */
public class GradingParseException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    /** Affected suite identifier or name, or {@code null}. */
    private final String suiteId;

    /** Exact field name causing the validation error, or {@code null}. */
    private final String field;

    /**
     * @param message description of the failure
     */
    public GradingParseException(final String message) {
        this(null, null, message, null);
    }

    /**
     * @param message description of the failure
     * @param cause original failure
     */
    public GradingParseException(final String message, final Throwable cause) {
        this(null, null, message, cause);
    }

    /**
     * @param targetSuiteId affected suite identifier or name
     * @param targetField exact field name causing the error
     * @param message description of the failure
     */
    public GradingParseException(final String targetSuiteId, final String targetField,
                                 final String message) {
        this(targetSuiteId, targetField, message, null);
    }

    /**
     * @param targetSuiteId affected suite identifier or name
     * @param targetField exact field name causing the error
     * @param message description of the failure
     * @param cause original failure
     */
    public GradingParseException(final String targetSuiteId, final String targetField,
                                 final String message, final Throwable cause) {
        super(message, cause);
        this.suiteId = targetSuiteId;
        this.field = targetField;
    }

    /**
     * @return affected suite identifier or name
     */
    public final String getSuiteId() {
        return suiteId;
    }

    /**
     * @return affected suite identifier or name
     */
    public final String getSuite() {
        return suiteId;
    }

    /**
     * @return exact field name causing the validation error
     */
    public final String getField() {
        return field;
    }
}
