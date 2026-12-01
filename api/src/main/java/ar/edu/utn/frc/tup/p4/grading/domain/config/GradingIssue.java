package ar.edu.utn.frc.tup.p4.grading.domain.config;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * @param field the YAML path of the field, such as {@code suites[1].points}
 * @param rule the broken rule
 * @param params the bounds of the rule; never the value received
 */
// HU-8.3-T3: one error of a draft grading.yml.
@SuppressWarnings("PMD.UnusedAssignment")
public record GradingIssue(String field, GradingRule rule, Map<String, Object> params) {

    /** Keeps an immutable copy of the params. */
    public GradingIssue {
        if (params == null || params.isEmpty()) {
            params = Map.of();
        } else {
            final Map<String, Object> safe = new LinkedHashMap<>();
            params.forEach((k, v) -> {
                if (k != null && v != null) {
                    safe.put(k, v);
                }
            });
            params = Collections.unmodifiableMap(safe);
        }
    }
}
