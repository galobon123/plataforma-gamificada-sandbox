package ar.edu.utn.frc.tup.p4.agent.result;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.Objects;

/**
 * The {@code compilation} section of the result (D5).
 *
 * @param status whether the code compiled
 * @param reason why compilation failed (optional, null when ok)
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record Compilation(CompilationState status, String reason) {

    /** The status is required. */
    public Compilation {
        Objects.requireNonNull(status, "status");
    }

    /**
     * Backward-compatible constructor for status only.
     *
     * @param compilationState the compilation state
     */
    public Compilation(CompilationState compilationState) {
        this(compilationState, null);
    }
}
