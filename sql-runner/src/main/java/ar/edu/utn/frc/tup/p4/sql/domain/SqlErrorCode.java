package ar.edu.utn.frc.tup.p4.sql.domain;

/**
 * Stable code of an error of a script, so the front can write its own message in the language
 * of the student instead of showing the technical one. The parameters each code carries are
 * listed on every constant.
 */
@SuppressWarnings("PMD.CommentSize")
public enum SqlErrorCode {
    /** The text is not valid SQL. Parameter {@code near}: the word where the engine gave up, empty at the end. */
    SYNTAX_ERROR,
    /** A table does not exist. Parameters {@code name} and, when a table is close, {@code suggestion}. */
    TABLE_NOT_FOUND,
    /** A column does not exist. Parameters {@code name} and, when a column is close, {@code suggestion}. */
    COLUMN_NOT_FOUND,
    /** A column name belongs to more than one table. Parameter {@code name}. */
    AMBIGUOUS_COLUMN,
    /** A T-SQL form this exercise engine does not run. Parameter {@code construct}, see {@link SqlConstruct}. */
    UNSUPPORTED_SYNTAX,
    /** The statement is not allowed in this exercise. Parameters {@code statement} and {@code kind}. */
    STATEMENT_NOT_ALLOWED,
    /** A constraint rejected the data. Parameter {@code constraint}, see {@link SqlConstraint}. */
    CONSTRAINT_VIOLATION,
    /** A value could not be converted or does not fit. */
    DATA_CONVERSION,
    /** A division by zero. */
    DIVISION_BY_ZERO,
    /** The script has nothing to run. */
    EMPTY_SCRIPT,
    /** The script is longer than allowed. Parameter {@code max}: the limit in characters. */
    SCRIPT_TOO_LONG,
    /** The script has more statements than allowed. Parameter {@code max}. */
    TOO_MANY_STATEMENTS,
    /** The last statement of a query did not return rows. */
    NO_RESULT,
    /** The script ran longer than allowed. */
    TIMEOUT,
    /** The script used more memory than allowed. */
    MEMORY,
    /** Anything else: the technical message is all there is. */
    UNKNOWN
}
