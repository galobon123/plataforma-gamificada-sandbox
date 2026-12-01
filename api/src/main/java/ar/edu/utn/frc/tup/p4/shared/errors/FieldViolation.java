package ar.edu.utn.frc.tup.p4.shared.errors;

import java.util.Map;

/**
 * One invalid field of a request, as an entry of {@code errors[]}. It never
 * carries the value the client sent (issue #287, rule 7).
 *
 * @param field the field's name as the client wrote it: the JSON property
 *              path ({@code source.repo}) or the header name
 * @param code why the field is invalid
 * @param params the constraint's bounds, such as {@code max}; empty when none
 */
public record FieldViolation(String field, FieldErrorCode code, Map<String, Object> params) {

    /**
     * Copies the bounds so the entry stays immutable.
     *
     * @param field the field's name as the client wrote it
     * @param code why the field is invalid
     * @param params the constraint's bounds
     */
    public FieldViolation {
        params = Map.copyOf(params);
    }
}
