package ar.edu.utn.frc.tup.p4.grading.domain.config;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

/**
 * Checks the {@code select} of one suite with the rules of {@link GradingSelect}.
 */
final class GradingSelectChecker {

    /** Field of the selected classes, inside the suite. */
    private static final String CLASSES = "select.classes";

    /** Field of the selected methods, inside the suite. */
    private static final String METHODS = "select.methods";

    /** Field of the selection, inside the suite. */
    private static final String SELECT = "select";

    /** Classes a method selection needs. */
    private static final int CLASSES_FOR_METHODS = 1;

    /** Zero-based index of the suite. */
    private final int index;

    /** Where the issues go. */
    private final GradingIssueCollector issues;

    /** How the names are written. */
    private final SelectorSyntax syntax;

    /**
     * @param suiteIndex zero-based index of the suite
     * @param collector where the issues go
     */
    GradingSelectChecker(final int suiteIndex, final GradingIssueCollector collector) {
        this(suiteIndex, collector, SelectorSyntax.JAVA);
    }

    /**
     * @param suiteIndex zero-based index of the suite
     * @param collector where the issues go
     * @param selectorSyntax how the names are written
     */
    GradingSelectChecker(final int suiteIndex, final GradingIssueCollector collector,
                         final SelectorSyntax selectorSyntax) {
        this.index = suiteIndex;
        this.issues = collector;
        this.syntax = selectorSyntax;
    }

    /**
     * @param raw the value of the {@code select} key
     * @return what the checks across suites need; null without a selection map
     */
    CheckedSelect check(final Object raw) {
        if (!(raw instanceof Map<?, ?> select)) {
            issues.suite(index, SELECT, raw == null ? GradingRule.REQUIRED : GradingRule.INVALID_FORMAT);
            return null;
        }
        for (final Object key : select.keySet()) {
            if (!GradingYamlParser.ALLOWED_SELECT_KEYS.contains(String.valueOf(key))) {
                issues.suite(index, SELECT + "." + key, GradingRule.UNKNOWN_KEY);
            }
        }
        final Object rawClasses = select.get("classes");
        final Object rawMethods = select.get("methods");
        final Names classes = checkNames(rawClasses, new NameRules(CLASSES, GradingSelect.MAX_CLASSES_PER_SUITE,
                false, syntax::isValidClass));
        // An empty methods list is allowed and interpreted as whole class (no method restriction),
        // consistent with BuildGradingManifest.methodsOf().
        final Names methods = rawMethods == null ? Names.NONE
                : checkNames(rawMethods, new NameRules(METHODS, GradingSelect.MAX_METHODS_PER_SUITE,
                        true, syntax::isValidMethod));
        if (sizeOf(rawMethods) > 0 && rawClasses instanceof List<?> && sizeOf(rawClasses) != CLASSES_FOR_METHODS) {
            issues.suite(index, METHODS, GradingRule.METHODS_NEED_ONE_CLASS);
        }
        return new CheckedSelect(sizeOf(rawClasses), sizeOf(rawMethods), classes.values(), methods.values(),
                classes.clean() && methods.clean());
    }

    private Names checkNames(final Object raw, final NameRules rules) {
        final String field = rules.field();
        final boolean forbiddenEmpty = raw instanceof List<?> list && list.isEmpty() && !rules.allowEmpty();
        if (!(raw instanceof List<?> items) || forbiddenEmpty) {
            issues.suite(index, field, raw == null || forbiddenEmpty ? GradingRule.REQUIRED : GradingRule.INVALID_FORMAT);
            return Names.BROKEN;
        }
        boolean clean = true;
        if (items.size() > rules.max()) {
            issues.suite(index, field, GradingRule.TOO_LONG, Map.of("max", rules.max()));
            clean = false;
        }
        final List<String> names = new ArrayList<>();
        final Set<String> seen = new HashSet<>();
        for (final Object item : items) {
            final GradingRule broken = ruleOf(item, rules.isValidName(), seen);
            if (broken != null) {
                issues.suite(index, field, broken);
                clean = false;
            }
            if (item instanceof String text) {
                names.add(text.trim());
            }
        }
        return new Names(names, clean);
    }

    // The rule a list item breaks, or null; a valid name is added to seen.
    private static GradingRule ruleOf(final Object item, final Predicate<String> isValidName,
                                      final Set<String> seen) {
        if (!(item instanceof String text) || text.isBlank()) {
            return GradingRule.REQUIRED;
        }
        final String name = text.trim();
        if (!isValidName.test(name)) {
            return GradingRule.INVALID_FORMAT;
        }
        return seen.add(name) ? null : GradingRule.DUPLICATE_ENTRY;
    }

    private static int sizeOf(final Object raw) {
        return raw instanceof List<?> list ? list.size() : 0;
    }

    /**
     * @param field the field of the list, inside the suite
     * @param max most entries the list accepts
     * @param allowEmpty whether an empty list is valid
     * @param isValidName the rule each trimmed name follows
     */
    private record NameRules(String field, int max, boolean allowEmpty, Predicate<String> isValidName) {
    }

    /**
     * @param values the trimmed names found
     * @param clean whether the list has no issue at all
     */
    private record Names(List<String> values, boolean clean) {

        /** An absent optional list. */
        static final Names NONE = new Names(List.of(), true);

        /** A list that is missing or is not a list. */
        static final Names BROKEN = new Names(List.of(), false);
    }

    /**
     * @param classCount entries under {@code classes}
     * @param methodCount entries under {@code methods}
     * @param classes the trimmed classes
     * @param methods the trimmed methods; empty when absent
     * @param clean whether classes and methods have no issue at all
     */
    record CheckedSelect(int classCount, int methodCount, List<String> classes, List<String> methods,
                         boolean clean) {
    }
}
