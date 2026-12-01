package ar.edu.utn.frc.tup.p4.grading.domain.tool;

import java.util.List;
import java.util.Optional;

/**
 * Read-only port for the predefined tools catalog (HU-12.3-T4).
 * The catalog is owned by the Sandbox; it never comes from the database.
 */
public interface ToolCatalog {

    /**
     * Returns the tool with the given identifier.
     *
     * @param toolId case-insensitive tool identifier (e.g. {@code "pmd"})
     * @return the tool, or empty if not found
     */
    Optional<PredefinedTool> findById(String toolId);

    /**
     * Returns all known tools in a stable order.
     *
     * @return immutable list of predefined tools
     */
    List<PredefinedTool> findAll();
}
