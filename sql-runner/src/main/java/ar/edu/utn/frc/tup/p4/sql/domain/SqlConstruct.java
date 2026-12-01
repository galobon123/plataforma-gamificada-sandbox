package ar.edu.utn.frc.tup.p4.sql.domain;

/**
 * T-SQL forms the exercise engine does not run, the values of the {@code construct} parameter of
 * an {@link SqlErrorCode#UNSUPPORTED_SYNTAX} error.
 */
@SuppressWarnings("PMD.CommentSize")
public enum SqlConstruct {
    /** {@code FULL [OUTER] JOIN}. */
    FULL_JOIN,
    /** {@code UPDATE t SET ... FROM ...}. */
    UPDATE_FROM_JOIN,
    /** {@code DELETE t FROM ... JOIN ...}. */
    DELETE_FROM_JOIN,
    /** {@code CONVERT(type, value, style)}. */
    CONVERT_STYLE,
    /** {@code CONSTRAINT name DEFAULT value}. */
    CONSTRAINT_DEFAULT,
    /** The system catalog: {@code sys.*}, {@code INFORMATION_SCHEMA}. */
    SYS_CATALOG,
    /** {@code SELECT ... INTO}. */
    SELECT_INTO,
    /** {@code DECLARE} and {@code @variables}. */
    VARIABLES,
    /** {@code EXEC} and {@code EXECUTE}. */
    EXEC
}
