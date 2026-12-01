package ar.edu.utn.frc.tup.p4.sqlcontract;

/** Service-authorized SQL purposes; none is an academic attempt-close event. */
public enum SqlOperation {
    /** Validate the teacher's setup, reference and verification on every dataset. */
    CERTIFY,
    /** Read visible tables or try an answer using only one visible dataset. */
    PREVIEW,
    /** Compare a frozen answer against every dataset in the frozen exercise. */
    GRADE
}
