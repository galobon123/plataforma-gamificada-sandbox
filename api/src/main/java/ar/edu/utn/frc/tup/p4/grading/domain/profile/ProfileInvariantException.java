package ar.edu.utn.frc.tup.p4.grading.domain.profile;

import java.util.Objects;

/** A profile invariant failure with a stable field independent of its message. */
public final class ProfileInvariantException extends IllegalArgumentException {

    private static final long serialVersionUID = 1L;

    /** Public snake_case field whose invariant was violated. */
    private final String field;

    /**
     * @param targetField stable field name for the invalid profile value
     * @param message description of the violated invariant
     */
    public ProfileInvariantException(final String targetField, final String message) {
        super(message);
        this.field = Objects.requireNonNull(targetField, "targetField");
    }

    /** @return the invalid field, without deriving it from the message */
    public String getField() {
        return field;
    }
}
