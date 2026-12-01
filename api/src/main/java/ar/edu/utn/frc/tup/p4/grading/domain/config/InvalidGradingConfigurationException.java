package ar.edu.utn.frc.tup.p4.grading.domain.config;

/**
 * Signals a validation failure in a grading.yml configuration.
 *
 * <p>Encapsulates the affected suite and field to allow consumers (such as G05
 * and API endpoints) to easily display descriptive errors.
 */
public class InvalidGradingConfigurationException extends GradingParseException {

    private static final long serialVersionUID = 1L;

    /**
     * @param message description of the validation failure
     */
    public InvalidGradingConfigurationException(final String message) {
        super(message);
    }

    /**
     * @param targetField exact field name causing the error
     * @param message description of the validation failure
     */
    public InvalidGradingConfigurationException(final String targetField, final String message) {
        super(null, targetField, message);
    }

    /**
     * @param targetSuiteId affected suite identifier or name
     * @param targetField exact field name causing the error
     * @param message description of the validation failure
     */
    public InvalidGradingConfigurationException(final String targetSuiteId,
                                                final String targetField,
                                                final String message) {
        super(targetSuiteId, targetField, message);
    }

    /**
     * @param targetSuiteId affected suite identifier or name
     * @param targetField exact field name causing the error
     * @param message description of the validation failure
     * @param cause original cause
     */
    public InvalidGradingConfigurationException(final String targetSuiteId,
                                                final String targetField,
                                                final String message,
                                                final Throwable cause) {
        super(targetSuiteId, targetField, message, cause);
    }
}
