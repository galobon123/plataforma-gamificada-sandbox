package ar.edu.utn.frc.tup.p4.grading.domain.config;

/**
 * A profile that is not in the catalog, or is inactive there (HU-9.2-T3).
 *
 * <p>Still an {@link InvalidGradingConfigurationException} on the field
 * {@code profile}, so existing callers are unaffected. It tells apart a profile
 * the Sandbox does not support from a missing or malformed {@code profile} key.
 */
public final class UnsupportedProfileException extends InvalidGradingConfigurationException {

    private static final long serialVersionUID = 1L;

    /**
     * @param message description of why the profile is not supported
     */
    public UnsupportedProfileException(final String message) {
        super("profile", message);
    }
}
