package ar.edu.utn.frc.tup.p4.grading.domain.config;

/**
 * Stable rule broken by a draft {@code grading.yml}; the form translates by it.
 */
// HU-8.3-T3: the names are a contract HU-8.3-T9 consumes. Add rules, never
// rename them.
public enum GradingRule {

    /** The text is not a YAML mapping. */
    YAML_SYNTAX(Kind.INVALID_FORMAT),

    /** A required field is missing or blank. */
    REQUIRED(Kind.REQUIRED),

    /** The field has the wrong type or shape. */
    INVALID_FORMAT(Kind.INVALID_FORMAT),

    /** The field is longer than its maximum. */
    TOO_LONG(Kind.TOO_LONG),

    /** The key is not part of the schema. */
    UNKNOWN_KEY(Kind.INVALID_VALUE),

    /** The schema version is not the supported one. */
    UNSUPPORTED_SCHEMA_VERSION(Kind.INVALID_VALUE),

    /** The profile is missing from the catalog or inactive. */
    UNSUPPORTED_PROFILE(Kind.INVALID_VALUE),

    /** The number must be greater than zero. */
    NON_POSITIVE(Kind.INVALID_VALUE),

    /** The limit is over the maximum of the profile. */
    LIMIT_EXCEEDED(Kind.INVALID_VALUE),

    /** The limit is under the minimum of the profile. */
    LIMIT_BELOW_MINIMUM(Kind.INVALID_VALUE),

    /** The scoring model is unknown. */
    UNKNOWN_SCORING(Kind.INVALID_VALUE),

    /** The visibility is unknown. */
    UNKNOWN_VISIBILITY(Kind.INVALID_VALUE),

    /** Another suite has the same id, ignoring case. */
    DUPLICATE_ID(Kind.INVALID_VALUE),

    /** The same class or method appears twice in the suite. */
    DUPLICATE_ENTRY(Kind.INVALID_VALUE),

    /** A test is already selected by another suite. */
    OVERLAP(Kind.INVALID_VALUE),

    /** Methods are selected with zero or several classes. */
    METHODS_NEED_ONE_CLASS(Kind.INVALID_VALUE),

    /**
     * The points of the suites do not add up to 100.
     *
     * @deprecated no longer emitted since #722: {@code points} are relative weights normalized to 100 when
     *     scoring. Kept so the contract (front, OpenAPI enum) stays compatible.
     */
    @Deprecated
    POINTS_SUM(Kind.INVALID_VALUE),

    /** A suite takes back an id reserved in {@code retiredIds}. */
    ID_RETIRED(Kind.INVALID_VALUE),

    /** The validator rejected the draft and no rule here explains it. */
    UNSPECIFIED(Kind.INVALID_VALUE);

    /** Generic kind of error the platform contract groups the rule into. */
    private final Kind kind;

    GradingRule(final Kind ruleKind) {
        this.kind = ruleKind;
    }

    /**
     * @return the generic kind of error
     */
    public Kind getKind() {
        return kind;
    }

    /**
     * Generic kinds of field error, as the platform contract names them.
     */
    public enum Kind {

        /** Missing or blank. */
        REQUIRED,

        /** Longer than allowed. */
        TOO_LONG,

        /** Wrong type or shape. */
        INVALID_FORMAT,

        /** Well formed but not accepted. */
        INVALID_VALUE
    }
}
