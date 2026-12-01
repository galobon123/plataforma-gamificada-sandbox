package ar.edu.utn.frc.tup.p4.agent.manifest;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Reads the composition of a manifest with the same rules as the API's {@code CompositionPlan}: unique well-formed
 * ids, a non-empty selection of declared components, and every suite on a selected component.
 * A version 1 manifest carries no composition key at all, so a v2 manifest is never read as v1.
 */
final class ManifestCompositions {

    /** Version 1 manifest: no composition. */
    private static final int SCHEMA_VERSION = 1;
    /** Composition manifest version. */
    static final int COMPOSITION_VERSION = 2;
    /** Per-component manifest version. */
    static final int PER_COMPONENT_VERSION = 3;
    /** Key of a component id, in {@code components[]} and in {@code suites[]}. */
    private static final String COMPONENT_ID_KEY = "component_id";
    /** Key of the declared components. */
    private static final String COMPONENTS_KEY = "components";
    /** Key of the graded components. */
    private static final String SELECTED_KEY = "selected_components";
    /** Key of the folder of a component inside the student's repository. */
    private static final String SOURCE_ROOT_KEY = "source_root";
    /**
     * Keys of a schema_version 2 {@code components[]} entry: the id and, on a selected component that does not live
     * at the repository root, its source root. Nothing the API does not send.
     */
    private static final Set<String> COMPONENT_KEYS = Set.of(COMPONENT_ID_KEY, SOURCE_ROOT_KEY);
    /** Key of the runner section. */
    private static final String RUNNER_KEY = "runner";
    /** Keys of a {@code components[]} entry for schema_version 3. */
    private static final Set<String> COMPONENT_KEYS_V3 = Set.of(
            COMPONENT_ID_KEY, SOURCE_ROOT_KEY, "tests_root", "depends_on", RUNNER_KEY);
    /** Component id format shared with Practical and the API's {@code ComponentIdFormat}. */
    private static final Pattern COMPONENT_ID = Pattern.compile("[a-z][a-z0-9-]{1,30}[a-z0-9]");

    private ManifestCompositions() {
    }

    /**
     * Reads {@code schema_version}: 1, 2 for a composition, or 3 for per-component; any other value is refused.
     *
     * @param root the document
     * @return the version
     * @throws ManifestException if the version is not 1, 2, or 3
     */
    static long version(Fields root) throws ManifestException {
        long schema = root.whole("schema_version");
        if (schema != SCHEMA_VERSION && schema != COMPOSITION_VERSION && schema != PER_COMPONENT_VERSION) {
            throw new ManifestException("schema_version must be " + SCHEMA_VERSION + ", "
                    + COMPOSITION_VERSION + " or " + PER_COMPONENT_VERSION);
        }
        return schema;
    }

    /**
     * The composition of a manifest of the given version.
     *
     * @param root   the document
     * @param schema the version read by {@link #version(Fields)}
     * @return the composition, null for version 1 and 3
     * @throws ManifestException if the composition breaks the rules of its version
     */
    static ManifestComposition of(Fields root, long schema) throws ManifestException {
        if (schema == PER_COMPONENT_VERSION) {
            return null;
        }
        return schema == COMPOSITION_VERSION ? read(root) : none(root);
    }

    /**
     * The component specs of a schema_version 3 manifest, or null for other versions.
     *
     * @param root   the document
     * @param schema the version read by {@link #version(Fields)}
     * @return the list of component specs, or null if schema is not 3
     * @throws ManifestException if the components break the schema 3 contract
     */
    @SuppressWarnings("PMD.ReturnEmptyCollectionRatherThanNull")
    static ComponentsRead components(Fields root, long schema) throws ManifestException {
        if (schema != PER_COMPONENT_VERSION) {
            return new ComponentsRead(null, Map.of());
        }
        return readComponents(root);
    }

    private static ComponentsRead readComponents(Fields root) throws ManifestException {
        List<String> selected = root.texts(SELECTED_KEY, true);
        if (selected.isEmpty()) {
            throw new ManifestException("selected_components must hold at least one component");
        }
        List<ManifestComponentSpec> specs = new ArrayList<>();
        List<String> declaredIds = new ArrayList<>();
        for (Fields component : root.objects(COMPONENTS_KEY, COMPONENT_KEYS_V3)) {
            String id = component.text(COMPONENT_ID_KEY);
            if (!COMPONENT_ID.matcher(id).matches() || declaredIds.contains(id)) {
                throw new ManifestException("components contains an invalid or repeated component_id");
            }
            declaredIds.add(id);
            specs.add(readComponentSpec(component, id, selected));
        }
        if (specs.isEmpty()) {
            throw new ManifestException("components must hold at least one component");
        }
        if (new HashSet<>(selected).size() != selected.size() || !declaredIds.containsAll(selected)) {
            throw new ManifestException("selected_components contains an unknown or repeated component_id");
        }
        Map<String, String> suiteComponents = validateSuitesV3(root, selected);
        return new ComponentsRead(specs, suiteComponents);
    }

    private static ManifestComponentSpec readComponentSpec(Fields component, String id, List<String> selected)
            throws ManifestException {
        if (selected.contains(id)) {
            String sourceRoot = component.text(SOURCE_ROOT_KEY);
            String testsRoot = component.text("tests_root");
            List<String> dependsOn = component.texts("depends_on", false);
            if (component.value(RUNNER_KEY) == null) {
                throw new ManifestException("components[]." + id + " must carry a runner");
            }
            ManifestRunner runner = ManifestParser.runnerOf(component.object(RUNNER_KEY, ManifestParser.RUNNER_KEYS));
            try {
                return new ManifestComponentSpec(id, sourceRoot, testsRoot, dependsOn, runner);
            } catch (IllegalArgumentException e) {
                throw new ManifestException(e.getMessage(), e);
            }
        }
        if (component.value(SOURCE_ROOT_KEY) != null || component.value("tests_root") != null
                || component.value("depends_on") != null || component.value(RUNNER_KEY) != null) {
            throw new ManifestException("components[]." + id
                    + " is a support component and must carry only component_id");
        }
        try {
            return new ManifestComponentSpec(id);
        } catch (IllegalArgumentException e) {
            throw new ManifestException(e.getMessage(), e);
        }
    }

    private static Map<String, String> validateSuitesV3(Fields root, List<String> selected) throws ManifestException {
        Map<String, String> suiteComponents = new LinkedHashMap<>();
        for (Fields suite : root.objects("suites", ManifestSuites.SUITE_KEYS)) {
            Optional<String> tagged = suite.textOptional(COMPONENT_ID_KEY);
            if (tagged.isEmpty()) {
                throw new ManifestException("suites[].component_id is required for schema_version 3");
            }
            if (!selected.contains(tagged.get())) {
                throw new ManifestException("suites[].component_id is not a selected component");
            }
            suiteComponents.put(suite.text("id"), tagged.get());
        }
        return suiteComponents;
    }

    /**
     * Refuses any composition key in a schema-version 1 manifest.
     *
     * @param root the document
     * @return null: a version 1 manifest has no composition
     * @throws ManifestException if a composition key is present
     */
    private static ManifestComposition none(Fields root) throws ManifestException {
        if (root.value(COMPONENTS_KEY) != null || root.value(SELECTED_KEY) != null) {
            throw new ManifestException("composition keys require schema_version 2");
        }
        for (Fields suite : root.objects("suites", ManifestSuites.SUITE_KEYS)) {
            if (suite.value(COMPONENT_ID_KEY) != null) {
                throw new ManifestException("suites[].component_id requires schema_version 2");
            }
        }
        return null;
    }

    /**
     * Reads the composition of a schema-version 2 manifest.
     *
     * @param root the document
     * @return the validated composition
     * @throws ManifestException if a plan rule is broken
     */
    private static ManifestComposition read(Fields root) throws ManifestException {
        List<String> components = components(root);
        List<String> selected = root.texts(SELECTED_KEY, true);
        if (selected.isEmpty()) {
            throw new ManifestException("selected_components must hold at least one component");
        }
        if (new HashSet<>(selected).size() != selected.size() || !components.containsAll(selected)) {
            throw new ManifestException("selected_components contains an unknown or repeated component_id");
        }
        Map<String, String> suiteComponents = new LinkedHashMap<>();
        for (Fields suite : root.objects("suites", ManifestSuites.SUITE_KEYS)) {
            Optional<String> tagged = suite.textOptional(COMPONENT_ID_KEY);
            if (tagged.isEmpty()) {
                throw new ManifestException("suites[].component_id is required for schema_version 2");
            }
            if (!selected.contains(tagged.get())) {
                throw new ManifestException("suites[].component_id is not a selected component");
            }
            suiteComponents.put(suite.text("id"), tagged.get());
        }
        return new ManifestComposition(components, selected, suiteComponents, sharedSourceRoot(root, selected));
    }

    private static List<String> components(Fields root) throws ManifestException {
        List<String> components = new ArrayList<>();
        for (Fields component : root.objects(COMPONENTS_KEY, COMPONENT_KEYS)) {
            String id = component.text(COMPONENT_ID_KEY);
            if (!COMPONENT_ID.matcher(id).matches() || components.contains(id)) {
                throw new ManifestException("components contains an invalid or repeated component_id");
            }
            components.add(id);
        }
        if (components.isEmpty()) {
            throw new ManifestException("components must hold at least one component");
        }
        return components;
    }

    /**
     * The one folder a schema-version 2 job is built from. The API writes {@code source_root} on every selected
     * component when they live in a folder and on none when they live at the repository root; a support component
     * never carries it. Anything else is a manifest the agent cannot run in one container, so it is refused instead
     * of guessing a folder.
     *
     * @param root     the document
     * @param selected the graded component ids
     * @return the shared source root, null for the repository root
     * @throws ManifestException if a support component carries one, the selected ones disagree, or it is unsafe
     */
    private static String sharedSourceRoot(Fields root, List<String> selected) throws ManifestException {
        Set<String> roots = new HashSet<>();
        int declared = 0;
        for (Fields component : root.objects(COMPONENTS_KEY, COMPONENT_KEYS)) {
            Optional<String> sourceRoot = component.textOptional(SOURCE_ROOT_KEY);
            if (sourceRoot.isEmpty()) {
                continue;
            }
            if (!selected.contains(component.text(COMPONENT_ID_KEY))) {
                throw new ManifestException("components[].source_root is only allowed on a selected component");
            }
            if (!ApiPaths.isSafeFolder(sourceRoot.get())) {
                throw new ManifestException("components[].source_root must be a relative folder of at most "
                        + ApiPaths.MAX_LENGTH + " characters, without empty or dot segments");
            }
            roots.add(sourceRoot.get());
            declared++;
        }
        if (declared == 0) {
            return null;
        }
        if (declared != selected.size() || roots.size() != 1) {
            throw new ManifestException("selected_components of a schema_version 2 manifest must share one "
                    + "source_root, or none of them may carry it");
        }
        return roots.iterator().next();
    }

    /**
     * Resultado de leer los componentes de un manifest schema_version 3: la lista de specs y el mapa de
     * suite a componente que ya se validó al leerlos.
     *
     * @param specs            los componentes, null para otra versión
     * @param suiteComponents  id de suite a id de componente, vacío para otra versión
     */
    record ComponentsRead(List<ManifestComponentSpec> specs, Map<String, String> suiteComponents) {
    }
}
