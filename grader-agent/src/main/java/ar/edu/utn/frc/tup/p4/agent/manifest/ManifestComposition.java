package ar.edu.utn.frc.tup.p4.agent.manifest;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Composition carried by a schema-version 2 manifest, already validated.
 *
 * @param components         declared component ids, in manifest order
 * @param selectedComponents the graded component ids; the others are support components
 * @param suiteComponents    suite id to the component it evaluates, in suite order
 * @param sourceRoot         folder of the selected components inside the student's repository, which the one
 *                           container of the job is built from; null for the repository root
 */
public record ManifestComposition(List<String> components, List<String> selectedComponents,
                                  Map<String, String> suiteComponents, String sourceRoot) {

    /** Keeps immutable copies. */
    public ManifestComposition {
        components = List.copyOf(Objects.requireNonNull(components, "components"));
        selectedComponents = List.copyOf(Objects.requireNonNull(selectedComponents, "selectedComponents"));
        suiteComponents = Collections.unmodifiableMap(
                new LinkedHashMap<>(Objects.requireNonNull(suiteComponents, "suiteComponents")));
    }

    /**
     * A composition graded from the repository root.
     *
     * @param declared declared component ids, in manifest order
     * @param graded   the graded component ids
     * @param suites   suite id to the component it evaluates
     */
    public ManifestComposition(List<String> declared, List<String> graded, Map<String, String> suites) {
        this(declared, graded, suites, null);
    }
}
