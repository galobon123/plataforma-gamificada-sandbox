package ar.edu.utn.frc.tup.p4.sql.domain;

/**
 * Kinds of constraint, the values of the {@code constraint} parameter of an
 * {@link SqlErrorCode#CONSTRAINT_VIOLATION} error.
 */
public enum SqlConstraint {
    /** A primary key value that already exists. */
    PRIMARY_KEY,
    /** A reference to a row that does not exist, or a row that is still referenced. */
    FOREIGN_KEY,
    /** A unique value that already exists. */
    UNIQUE,
    /** A {@code CHECK} condition that is false. */
    CHECK,
    /** A {@code NULL} in a column that does not accept it. */
    NOT_NULL
}
