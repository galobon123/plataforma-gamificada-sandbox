package ar.edu.utn.frc.tup.p4.grading.domain.manifest;

import java.util.List;
import java.util.Objects;

/**
 * The composition block of a manifest {@code schema_version: 2}: which components exist and which of them the
 * professor selected for grading. It carries no weights and no points; those stay in {@code grading.yml}.
 *
 * <p>A v2 job grades every selected component in one container, so it has one project folder inside the student's
 * repository: {@code sourceRoot}. It is null when that folder is the repository root, and then the wire form is
 * byte-identical to the one built before the field existed.</p>
 *
 * @param components every declared component id, in declaration order
 * @param selectedComponents the component ids that are graded
 * @param sourceRoot relative path of the selected components inside the student's repository, null for the
 *                   repository root
 */
public record ManifestComposition(List<String> components, List<String> selectedComponents, String sourceRoot) {

    /** The repository root: never written, an absent source root already means it. */
    private static final String REPOSITORY_ROOT = ".";

    /**
     * Copies the lists; their content is validated by {@link GradingManifest} against its suites.
     */
    public ManifestComposition {
        Objects.requireNonNull(components, "components");
        Objects.requireNonNull(selectedComponents, "selectedComponents");
        components = List.copyOf(components);
        selectedComponents = List.copyOf(selectedComponents);
        if (sourceRoot != null && (sourceRoot.isBlank() || REPOSITORY_ROOT.equals(sourceRoot))) {
            throw new IllegalArgumentException("sourceRoot is null for the repository root, never blank or '.'");
        }
    }

    /**
     * A composition whose selected components live at the repository root.
     *
     * @param declared every declared component id, in declaration order
     * @param graded the component ids that are graded
     */
    public ManifestComposition(final List<String> declared, final List<String> graded) {
        this(declared, graded, null);
    }

    /**
     * @param componentId a declared component id
     * @return the source root written next to that component on the wire: the job's source root for a selected
     *         component, null for a support component or when the job grades the repository root
     */
    public String sourceRootOf(final String componentId) {
        return selectedComponents.contains(componentId) ? sourceRoot : null;
    }
}
