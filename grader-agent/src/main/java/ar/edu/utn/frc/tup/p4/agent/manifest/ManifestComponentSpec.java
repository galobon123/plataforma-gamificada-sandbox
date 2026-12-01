package ar.edu.utn.frc.tup.p4.agent.manifest;

import java.util.List;
import java.util.Objects;

/**
 * One component of a manifest {@code schema_version: 3}: a support component (declared but not selected) carries
 * only its id and never runs; a selected one also carries where its source and its hidden tests live, the other
 * components it declares as dependencies, and its own runner. A component is selected exactly when
 * {@link #runner()} is not null.
 *
 * @param componentId component id
 * @param sourceRoot relative path of the component inside the student's repo, null for a support component
 * @param testsRoot relative path of the component's hidden tests, null for a support component
 * @param dependsOn component ids this one depends on, null for a support component, copied when present
 * @param runner image and limits this component runs under, null for a support component
 */
public record ManifestComponentSpec(String componentId, String sourceRoot, String testsRoot,
                                    List<String> dependsOn, ManifestRunner runner) {

    /**
     * A support component: declared, not selected, never runs.
     *
     * @param id component id
     */
    public ManifestComponentSpec(String id) {
        this(id, null, null, null, null);
    }

    /**
     * Validates the id and that a selected component carries every one of the other four fields, a support one
     * none of them.
     */
    public ManifestComponentSpec {
        Objects.requireNonNull(componentId, "componentId");
        if (componentId.isBlank()) {
            throw new IllegalArgumentException("components[].component_id must not be blank");
        }
        boolean anySelectedField = sourceRoot != null || testsRoot != null || dependsOn != null || runner != null;
        if (anySelectedField) {
            if (sourceRoot == null || testsRoot == null || dependsOn == null || runner == null) {
                throw new IllegalArgumentException("components[]." + componentId
                        + " must carry source_root, tests_root, depends_on and runner together, or none of them");
            }
            dependsOn = List.copyOf(dependsOn);
        }
    }
}
