package ar.edu.utn.frc.tup.p4.shared.errors;

import java.net.URI;
import java.util.Locale;

/**
 * Maps a stable error {@code code} to its RFC 9457 {@code type} URI,
 * reconciling this API's {@code title}/{@code code} convention with the
 * platform-wide contract (issue #108).
 *
 * @see <a href="https://www.rfc-editor.org/rfc/rfc9457">RFC 9457</a>
 */
public final class ProblemTypeCatalog {

    /** Prefix every error {@code type} URI shares. */
    private static final String BASE_URI = "https://tpi.utn.frc/errors/";

    private ProblemTypeCatalog() {
    }

    /**
     * @param code the stable error code
     * @return the RFC 9457 {@code type} URI for that code
     */
    public static URI typeFor(final String code) {
        return URI.create(BASE_URI + code.toLowerCase(Locale.ROOT).replace('_', '-'));
    }
}
