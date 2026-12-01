package ar.edu.utn.frc.tup.p4.runner.suites;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * The suites of a run, in the order they are executed.
 *
 * @param suites at least one and at most {@link SuitesFile#MAX_SUITES}, with distinct ids
 */
@SuppressWarnings("PMD.CommentSize")
public record SuitesSpec(List<SuiteSpec> suites) {

    /**
     * Validates the list and keeps its own immutable copy.
     */
    public SuitesSpec {
        Objects.requireNonNull(suites, "suites");
        suites = List.copyOf(suites);
        if (suites.isEmpty()) {
            throw new IllegalArgumentException("there must be at least one suite");
        }
        if (suites.size() > SuitesFile.MAX_SUITES) {
            throw new IllegalArgumentException("there are " + suites.size() + " suites and the most is "
                    + SuitesFile.MAX_SUITES);
        }
        Map<String, String> ids = new HashMap<>();
        for (SuiteSpec suite : suites) {
            String lower = suite.id().toLowerCase(Locale.ROOT);
            String previous = ids.putIfAbsent(lower, suite.id());
            if (previous != null) {
                throw new IllegalArgumentException("the suite id " + Untrusted.quote(suite.id())
                        + " collides with " + Untrusted.quote(previous));
            }
        }
    }
}
