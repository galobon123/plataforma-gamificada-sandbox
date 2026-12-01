package ar.edu.utn.frc.tup.p4.grading.domain.target;

/**
 * One validation problem of a request field.
 *
 * @param field request field name (as sent by the client)
 * @param code  stable machine-readable problem code
 */
public record FieldError(String field, String code) {
}
