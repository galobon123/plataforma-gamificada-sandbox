package ar.edu.utn.frc.tup.p4.shared.errors;

import java.util.UUID;
import lombok.Getter;

/**
 * Exception thrown when the reports column is corrupt.
 */
@Getter
public class CorruptReportsColumnException extends RuntimeException {

    /**
     * Serialization version identifier.
     */
    private static final long serialVersionUID = 1L;

    /**
     * The execution id.
     */
    private final UUID executionId;

    /**
     * The length of the column in characters.
     */
    private final int columnLength;

    /**
     * Motivo detallado de la corrupción.
     */
    public enum Reason {
        /** El JSON está mal formado o no es un arreglo de reportes. */
        INVALID_JSON,
        /** Un reporte no tiene nombre o contenido. */
        INCOMPLETE_REPORT
    }

    /**
     * El motivo detallado de la corrupción.
     */
    private final Reason reason;

    /**
     * Creates a new exception for a corrupt reports column.
     *
     * @param id the execution id
     * @param length the length of the column
     * @param corruptionReason the specific reason for corruption
     */
    public CorruptReportsColumnException(final UUID id, final int length, final Reason corruptionReason) {
        super("The reports column is corrupt");
        this.executionId = id;
        this.columnLength = length;
        this.reason = corruptionReason;
    }
}
