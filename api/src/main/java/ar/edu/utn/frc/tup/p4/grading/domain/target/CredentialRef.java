package ar.edu.utn.frc.tup.p4.grading.domain.target;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Reference to a secret stored outside the database (e.g. {@code env:GITHUB_ACTIONS_TOKEN}).
 * Never holds or logs the secret value itself; exception messages never echo invalid input.
 *
 * @param scheme the reference scheme (currently only {@code "env"})
 * @param name the environment variable name matching {@code [A-Z][A-Z0-9_]{2,63}}
 */
public record CredentialRef(String scheme, String name) {

    /** Supported environment variable scheme. */
    public static final String ENV_SCHEME = "env";

    private static final Pattern REF_PATTERN =
            Pattern.compile("^env:([A-Z][A-Z0-9_]{2,63})$");

    private static final Pattern NAME_PATTERN =
            Pattern.compile("^[A-Z][A-Z0-9_]{2,63}$");

    private static final String INVALID_REF_MESSAGE =
            "Invalid credential reference format";

    /**
     * Validates scheme and variable name without echoing the rejected input.
     */
    public CredentialRef {
        if (!ENV_SCHEME.equals(scheme) || name == null || !NAME_PATTERN.matcher(name).matches()) {
            throw new IllegalArgumentException(INVALID_REF_MESSAGE);
        }
    }

    /**
     * Parses a raw credential reference string such as {@code env:GITHUB_ACTIONS_TOKEN}.
     *
     * @param raw the raw credential reference
     * @return the validated {@link CredentialRef}
     * @throws IllegalArgumentException with a fixed message if {@code raw} is null or invalid
     */
    public static CredentialRef parse(final String raw) {
        if (raw == null) {
            throw new IllegalArgumentException(INVALID_REF_MESSAGE);
        }
        final Matcher matcher = REF_PATTERN.matcher(raw);
        if (!matcher.matches()) {
            throw new IllegalArgumentException(INVALID_REF_MESSAGE);
        }
        return new CredentialRef(ENV_SCHEME, matcher.group(1));
    }

    /**
     * Returns the canonical {@code env:<NAME>} representation (never a secret value).
     *
     * @return the credential reference string
     */
    @Override
    public String toString() {
        return scheme + ":" + name;
    }
}
