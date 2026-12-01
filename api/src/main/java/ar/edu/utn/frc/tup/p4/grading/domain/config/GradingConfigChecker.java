package ar.edu.utn.frc.tup.p4.grading.domain.config;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import org.yaml.snakeyaml.error.Mark;
import org.yaml.snakeyaml.error.MarkedYAMLException;
import org.yaml.snakeyaml.error.YAMLException;

/**
 * Finds every error of a rejected draft {@code grading.yml} at once.
 */
// HU-8.3-T3: the validator still decides whether a draft is valid; it stops
// at the first error. This checker runs only after a rejection and evaluates
// each rule on its own, so the form can show all errors with their field.
// GradingConfigCheckerConsistencyTest keeps both in agreement.
public final class GradingConfigChecker {

    /** Field of the whole draft. */
    private static final String GRADING_CONFIG = "grading_config";

    private GradingConfigChecker() {
        // Utility class.
    }

    /**
     * @param yaml the full draft
     * @param policy the profile and limit policy the validator used
     * @return every error found; empty when the draft breaks no rule here
     */
    public static GradingCheckReport check(final String yaml, final GradingProfileLimitPolicy policy) {
        final GradingIssueCollector issues = new GradingIssueCollector();
        if (yaml == null || yaml.isBlank()) {
            issues.root(GRADING_CONFIG, GradingRule.YAML_SYNTAX);
        } else if (yaml.getBytes(StandardCharsets.UTF_8).length > GradingConfig.MAX_YAML_BYTES) {
            issues.root(GRADING_CONFIG, GradingRule.TOO_LONG, Map.of("max", GradingConfig.MAX_YAML_BYTES));
        } else {
            checkLoaded(yaml, policy, issues);
        }
        return issues.report();
    }

    /**
     * The fallback when the validator rejected a draft the checker finds valid.
     *
     * @param yaml the full draft
     * @param cause the exception of the validator
     * @return one {@link GradingRule#UNSPECIFIED} issue on the field of the exception
     */
    public static GradingCheckReport unspecified(final String yaml, final GradingParseException cause) {
        final GradingIssueCollector issues = new GradingIssueCollector();
        issues.root(pathOf(yaml, cause), GradingRule.UNSPECIFIED);
        return issues.report();
    }

    private static void checkLoaded(final String yaml, final GradingProfileLimitPolicy policy,
                                    final GradingIssueCollector issues) {
        final Object loaded;
        try {
            loaded = GradingYamlParser.createYaml().load(yaml);
        } catch (final YAMLException | IllegalArgumentException | ClassCastException ex) {
            issues.root(GRADING_CONFIG, GradingRule.YAML_SYNTAX, positionOf(ex));
            return;
        }
        if (loaded instanceof Map<?, ?> root) {
            new GradingRootChecker(root, policy, issues).check();
        } else {
            issues.root(GRADING_CONFIG, GradingRule.YAML_SYNTAX);
        }
    }

    // Line and column are 1-based, as an editor shows them.
    private static Map<String, Object> positionOf(final RuntimeException ex) {
        if (ex instanceof MarkedYAMLException marked && marked.getProblemMark() != null) {
            final Mark mark = marked.getProblemMark();
            return Map.of("line", mark.getLine() + 1, "column", mark.getColumn() + 1);
        }
        return Map.of();
    }

    private static String pathOf(final String yaml, final GradingParseException cause) {
        if (cause.getField() == null) {
            return GRADING_CONFIG;
        }
        if (cause.getField().startsWith("suites[")) {
            return cause.getField();
        }
        final int index = cause.getSuiteId() == null ? -1 : lastSuiteWithId(yaml, cause.getSuiteId());
        return index < 0 ? cause.getField() : GradingIssueCollector.suitePath(index, cause.getField());
    }

    // The last one, because a duplicate id is reported on its second suite.
    private static int lastSuiteWithId(final String yaml, final String suiteId) {
        final Object loaded;
        try {
            loaded = GradingYamlParser.createYaml().load(yaml);
        } catch (final YAMLException | IllegalArgumentException | ClassCastException ex) {
            return -1;
        }
        if (loaded instanceof Map<?, ?> root && root.get("suites") instanceof List<?> suites) {
            for (int i = suites.size() - 1; i >= 0; i--) {
                if (suites.get(i) instanceof Map<?, ?> suite && suite.get("id") instanceof String id
                        && suiteId.equals(id.trim())) {
                    return i;
                }
            }
        }
        return -1;
    }
}
