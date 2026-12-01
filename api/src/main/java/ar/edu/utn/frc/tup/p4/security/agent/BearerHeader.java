package ar.edu.utn.frc.tup.p4.security.agent;

/**
 * Reads the credential of a Bearer {@code Authorization} header; the scheme is
 * case-insensitive (RFC 7235).
 */
public final class BearerHeader {

    /** Scheme and the space that separates it from the credential. */
    private static final String PREFIX = "Bearer ";

    private BearerHeader() {
    }

    /**
     * @param authorizationHeader the raw Authorization header, may be null
     * @return the credential, empty if absent; null if not Bearer
     */
    public static String tokenOf(final String authorizationHeader) {
        if (authorizationHeader == null
                || !authorizationHeader.regionMatches(true, 0, PREFIX, 0, PREFIX.length())) {
            return null;
        }
        return authorizationHeader.substring(PREFIX.length()).trim();
    }
}
