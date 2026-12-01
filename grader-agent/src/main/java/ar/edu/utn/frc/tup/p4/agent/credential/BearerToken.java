package ar.edu.utn.frc.tup.p4.agent.credential;

/**
 * A token for one call; {@code toString()} is redacted so it cannot reach logs.
 *
 * @param value the raw token, to put in the Authorization header only
 */
public record BearerToken(String value) {

    /** The token is required. */
    public BearerToken {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("token must not be blank");
        }
    }

    @Override
    public String toString() {
        return "BearerToken[REDACTED]";
    }
}
