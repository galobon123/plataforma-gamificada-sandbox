package ar.edu.utn.frc.tup.p4.grading.domain.config;


/**
 * Immutable execution limits defined in grading.yml.
 *
 * @param timeoutSec maximum execution timeout in seconds
 * @param memoryMb maximum memory limit in megabytes
 */
public record GradingLimits(Integer timeoutSec, Integer memoryMb) {

    /** Prefix literal for limit exceeded error messages. */
    private static final String LIMITE_EXCEDIDO_PREFIX = "limit exceeded: field '";

    /** Prefix literal for below-minimum error messages. */
    private static final String BELOW_MINIMUM_PREFIX = "limit below minimum: field '";

    /** Closes the profile name and opens the limit value in limit error messages. */
    private static final String QUOTE_OPEN = "' (";

    /**
     * Default constructor for empty limits.
     */
    public GradingLimits() {
        this(null, null);
    }

    /**
     * Validates limits against the given profile and policy. If policy is null,
     * only non-zero positive bounds are validated without catalog checks.
     *
     * @param profile the language profile
     * @param policy policy defining maximum profile limits, or null
     * @throws GradingParseException if limits exceed profile limits
     */
    public void validate(final String profile, final GradingProfileLimitPolicy policy) {
        final ProfileLimits resolved = (profile != null && policy != null)
                ? policy.resolveLimits(profile)
                : null;
        validateTimeout(profile, resolved);
        validateMemory(profile, resolved);
    }

    private void validateTimeout(final String profile, final ProfileLimits resolved) {
        if (timeoutSec == null) {
            return;
        }
        if (timeoutSec <= 0) {
            throw new InvalidGradingConfigurationException(null, "limits.timeoutSec",
                    LIMITE_EXCEDIDO_PREFIX + "limits.timeoutSec' must be greater than 0");
        }
        if (resolved != null && timeoutSec > resolved.maxTimeoutSec()) {
            throw new InvalidGradingConfigurationException(null, "limits.timeoutSec",
                    LIMITE_EXCEDIDO_PREFIX + "limits.timeoutSec' (" + timeoutSec
                    + "s) exceeds the profile maximum '" + profile + QUOTE_OPEN + resolved.maxTimeoutSec() + "s)");
        }
        if (resolved != null && timeoutSec < resolved.minTimeoutSec()) {
            throw new InvalidGradingConfigurationException(null, "limits.timeoutSec",
                    BELOW_MINIMUM_PREFIX + "limits.timeoutSec' (" + timeoutSec
                    + "s) is below the profile minimum '" + profile + QUOTE_OPEN + resolved.minTimeoutSec() + "s)");
        }
    }

    private void validateMemory(final String profile, final ProfileLimits resolved) {
        if (memoryMb == null) {
            return;
        }
        if (memoryMb <= 0) {
            throw new InvalidGradingConfigurationException(null, "limits.memoryMb",
                    LIMITE_EXCEDIDO_PREFIX + "limits.memoryMb' must be greater than 0");
        }
        if (resolved != null && memoryMb > resolved.maxMemoryMb()) {
            throw new InvalidGradingConfigurationException(null, "limits.memoryMb",
                    LIMITE_EXCEDIDO_PREFIX + "limits.memoryMb' (" + memoryMb
                    + "MB) exceeds the profile maximum '" + profile + QUOTE_OPEN + resolved.maxMemoryMb() + "MB)");
        }
        if (resolved != null && memoryMb < resolved.minMemoryMb()) {
            throw new InvalidGradingConfigurationException(null, "limits.memoryMb",
                    BELOW_MINIMUM_PREFIX + "limits.memoryMb' (" + memoryMb
                    + "MB) is below the profile minimum '" + profile + QUOTE_OPEN + resolved.minMemoryMb() + "MB)");
        }
    }

    /**
     * Validates limits structure (timeout and memory > 0) without catalog policy.
     */
    public void validate() {
        validate(null, null);
    }

    /**
     * @return maximum execution timeout in seconds
     */
    public Integer getTimeoutSec() {
        return timeoutSec;
    }

    /**
     * @return maximum memory limit in megabytes
     */
    public Integer getMemoryMb() {
        return memoryMb;
    }
}
