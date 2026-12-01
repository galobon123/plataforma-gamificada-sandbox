package ar.edu.utn.frc.tup.p4.grading.domain.composition;

import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;

/**
 * The explicit capability announcement of an agent: the request header {@value #HEADER} carries a comma-separated
 * list of tokens. {@value #COMPOSITION_V2} declares that the agent reads manifest {@code schema_version: 2}, and
 * {@value #COMPOSITION_V3} declares {@code schema_version: 3}; an agent may announce both. Anything else, including
 * an absent, blank or unknown header, announces nothing, so the agent is a version 1 agent.
 */
public final class AgentCapabilities {

    /** Request header the agent sends with the manifest request. */
    public static final String HEADER = "X-Agent-Capabilities";

    /** Token that declares support for manifest {@code schema_version: 2}. */
    public static final String COMPOSITION_V2 = "composition-v2";

    /** Token that declares support for manifest {@code schema_version: 3}. */
    public static final String COMPOSITION_V3 = "composition-v3";

    /** Manifest version declared by {@link #COMPOSITION_V2}. */
    private static final int V2 = 2;

    /** Manifest version declared by {@link #COMPOSITION_V3}. */
    private static final int V3 = 3;

    private AgentCapabilities() {
        // Utility class
    }

    /**
     * @param headerValue the raw header value, null when the header is absent
     * @return the manifest versions the agent declared beyond version 1, empty when it declared none
     */
    public static Set<Integer> manifestVersions(final String headerValue) {
        if (headerValue == null) {
            return Set.of();
        }
        final Set<Integer> found = new LinkedHashSet<>();
        for (final String token : headerValue.split(",")) {
            final String normalized = token.strip().toLowerCase(Locale.ROOT);
            if (COMPOSITION_V2.equals(normalized)) {
                found.add(V2);
            } else if (COMPOSITION_V3.equals(normalized)) {
                found.add(V3);
            }
        }
        return Set.copyOf(found);
    }
}
