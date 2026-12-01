package ar.edu.utn.frc.tup.p4.grading.domain.profile;

import java.util.List;

/** Card type supported by a grading profile.
 * @param id card type identifier ('methods', 'class')
 * @param label display label
 * @param selectors selectors configured for this card type */
public record CardType(String id, String label, List<CardSelector> selectors) {

    /** Identifier for methods card type. */
    public static final String TYPE_METHODS = "methods";

    /** Identifier for class card type. */
    public static final String TYPE_CLASS = "class";

    /** Required field across all card types. */
    public static final String FIELD_CLASSES = "classes";

    /** Optional field for methods card type. */
    public static final String FIELD_METHODS = "methods";

    /** Expected single class cardinality. */
    public static final int EXACTLY_ONE = 1;

    /** Public profile field containing card definitions. */
    private static final String PROFILE_FIELD = "card_types";

    /**
     * Compact constructor validating card type invariants.
     */
    public CardType {
        if (id == null || id.isBlank()) {
            throw new ProfileInvariantException(PROFILE_FIELD, "id must not be blank");
        }
        if (label == null || label.isBlank()) {
            throw new ProfileInvariantException(PROFILE_FIELD, "label must not be blank");
        }
        if (selectors == null || selectors.isEmpty()) {
            throw new ProfileInvariantException(PROFILE_FIELD, "selectors must not be empty");
        }
        selectors = List.copyOf(selectors);

        final boolean hasClasses = selectors.stream().anyMatch(s -> FIELD_CLASSES.equals(s.field()));
        if (!hasClasses) {
            throw new ProfileInvariantException(PROFILE_FIELD, "selectors must declare the classes selector");
        }

        if (TYPE_METHODS.equals(id)) {
            final CardSelector classesSelector = selectors.stream()
                    .filter(s -> FIELD_CLASSES.equals(s.field()))
                    .findFirst()
                    .orElseThrow();
            if (classesSelector.min() != EXACTLY_ONE || classesSelector.max() != EXACTLY_ONE) {
                throw new ProfileInvariantException(PROFILE_FIELD,
                        "methods card type requires exactly 1 class (min=1, max=1)");
            }
            final CardSelector methodsSelector = selectors.stream()
                    .filter(s -> FIELD_METHODS.equals(s.field()))
                    .findFirst()
                    .orElseThrow(() -> new ProfileInvariantException(PROFILE_FIELD,
                            "methods card type requires methods selector"));
            if (methodsSelector.min() != EXACTLY_ONE || methodsSelector.max() > CardSelector.MAX_CARDINALITY) {
                throw new ProfileInvariantException(PROFILE_FIELD, "methods card type requires 1..100 methods");
            }
        } else if (TYPE_CLASS.equals(id)) {
            final CardSelector classesSelector = selectors.stream()
                    .filter(s -> FIELD_CLASSES.equals(s.field()))
                    .findFirst()
                    .orElseThrow();
            if (classesSelector.min() != EXACTLY_ONE || classesSelector.max() != EXACTLY_ONE) {
                throw new ProfileInvariantException(PROFILE_FIELD,
                        "class card type requires exactly 1 class (min=1, max=1)");
            }
        }
    }
}
