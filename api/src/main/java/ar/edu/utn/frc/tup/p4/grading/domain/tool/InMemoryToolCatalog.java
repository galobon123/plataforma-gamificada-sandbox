package ar.edu.utn.frc.tup.p4.grading.domain.tool;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Thread-safe, immutable in-memory implementation of {@link ToolCatalog} (HU-12.3-T4).
 * The catalog is pre-populated with the Sandbox's predefined tools; no database access is needed.
 */
public final class InMemoryToolCatalog implements ToolCatalog {

    /** Ordered list of all known tools. */
    private final List<PredefinedTool> tools;

    /** Index for O(1) lookup by lowercase id. */
    private final Map<String, PredefinedTool> byId;

    /**
     * @param initialTools the predefined tools, in the order they should be listed
     */
    public InMemoryToolCatalog(final List<PredefinedTool> initialTools) {
        this.tools = List.copyOf(initialTools);
        this.byId = initialTools.stream().collect(Collectors.toUnmodifiableMap(
                t -> t.id().toLowerCase(Locale.ROOT), Function.identity()));
    }

    @Override
    public Optional<PredefinedTool> findById(final String toolId) {
        if (toolId == null || toolId.isBlank()) {
            return Optional.empty();
        }
        return Optional.ofNullable(byId.get(toolId.toLowerCase(Locale.ROOT).strip()));
    }

    @Override
    public List<PredefinedTool> findAll() {
        return tools;
    }
}
