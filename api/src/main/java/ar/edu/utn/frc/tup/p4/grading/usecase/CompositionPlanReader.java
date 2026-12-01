package ar.edu.utn.frc.tup.p4.grading.usecase;

import ar.edu.utn.frc.tup.p4.grading.domain.composition.CompositionPlan;
import ar.edu.utn.frc.tup.p4.grading.domain.composition.InvalidCompositionPlanException;
import ar.edu.utn.frc.tup.p4.grading.domain.composition.PlanViolation;
import ar.edu.utn.frc.tup.p4.grading.domain.config.GradingConfig;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Builds the composition plan of a job from its persisted inputs only (option A, agreed with Practical): the
 * private evaluation {@code tests/composition-evaluation.json} inside the stored tests tarball, which says what the
 * professor selected, and {@code suite_to_component} of the stored {@code grading.yml}, which places every suite in
 * a component. It never builds a parallel manifest: points, scoring and visibility stay in {@code grading.yml}.
 *
 * <p>Neither input present is the unchanged v1 job. One without the other, or a file that is not a readable
 * {@code composition_version: 2} document, is refused, so a composition is never graded as v1.
 */
// A JSON-parsing boundary reads many foreign JsonNode accessors by nature (high ATFD); splitting it into
// per-field reader classes would add indirection with no real cohesion gain over the small private helpers below.
@SuppressWarnings("PMD.GodClass")
public final class CompositionPlanReader {

    /** Path of Practical's private evaluation, relative to the tests repository root. */
    public static final String EVALUATION_PATH = "tests/composition-evaluation.json";

    /** Same bound as Practical's composition parser (256 KiB). */
    static final int MAX_EVALUATION_BYTES = 256 * 1024;

    /** The only private evaluation version a composition plan is built from. */
    private static final int COMPOSITION_VERSION = 2;

    /** JSON field that lists the declared components, read once per evaluation. */
    private static final String COMPONENTS_FIELD = "components";

    /** Strict reader: a repeated key is refused instead of the last one winning. */
    private static final ObjectMapper JSON = new ObjectMapper()
            .enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION);

    private CompositionPlanReader() {
        // Utility class
    }

    /**
     * Same as {@link #read(GradingConfig, byte[], Map)} for a dispatch that declares no stack.
     *
     * @param config the job's grading configuration
     * @param testsTarball the job's stored tests tarball, null when there is none
     * @return the plan, empty for a v1 job
     * @throws InvalidCompositionPlanException when the inputs describe a broken or incomplete composition
     * @throws TarballEntryException when the tarball cannot be read
     */
    public static Optional<CompositionPlan> read(final GradingConfig config, final byte[] testsTarball) {
        return read(config, testsTarball, Map.of());
    }

    /**
     * Builds the plan. The stack of a component is decided by the dispatch ({@code component_stacks} of the
     * execution request, Practical's frozen composition); a {@code stack_id} in the evaluation file is only compared
     * with it and never decides.
     *
     * @param config the job's grading configuration
     * @param testsTarball the job's stored tests tarball, null when there is none
     * @param dispatchStacks stack id by component id, as the dispatch declared them; empty when none
     * @return the plan, empty for a v1 job
     * @throws InvalidCompositionPlanException when the inputs describe a broken or incomplete composition, or the
     *         evaluation and the dispatch disagree on a stack
     * @throws TarballEntryException when the tarball cannot be read
     */
    public static Optional<CompositionPlan> read(final GradingConfig config, final byte[] testsTarball,
                                                 final Map<String, String> dispatchStacks) {
        final Map<String, String> suiteToComponent = config.getSuiteToComponent();
        final Optional<byte[]> evaluation = testsTarball == null
                ? Optional.empty()
                : TarballEntryReader.find(testsTarball, EVALUATION_PATH, MAX_EVALUATION_BYTES);
        if (suiteToComponent.isEmpty() && evaluation.isEmpty()) {
            // Stacks only make sense for a composition; a v1 job must never be graded as a console job because of them.
            if (!dispatchStacks.isEmpty()) {
                throw new InvalidCompositionPlanException(PlanViolation.COMPOSITION_REQUIRED);
            }
            return Optional.empty();
        }
        if (suiteToComponent.isEmpty() || evaluation.isEmpty()) {
            throw new InvalidCompositionPlanException(PlanViolation.COMPOSITION_INCOMPLETE);
        }
        final JsonNode root = parse(evaluation.get());
        final List<String> selected = texts(root.path("selected_components"));
        // A selected component that carries no hidden tests may be absent from components[]; a repeated
        // component_id is kept so the plan refuses it instead of merging two components into one.
        final JsonNode components = root.path(COMPONENTS_FIELD);
        final List<String> declared = componentIds(components);
        selected.stream().filter(id -> !declared.contains(id)).forEach(declared::add);
        final Map<String, String> sourceRoots = sourceRoots(components);
        final Map<String, List<String>> dependsOn = dependsOn(components);
        return Optional.of(CompositionPlan.of(declared, selected, suiteToComponent,
                ComponentStackAuthority.decide(declared, components, dispatchStacks),
                sourceRoots, dependsOn));
    }

    private static Map<String, String> sourceRoots(final JsonNode components) {
        if (!components.isArray()) {
            return Map.of();
        }
        final Map<String, String> roots = new LinkedHashMap<>();
        for (final JsonNode component : components) {
            final JsonNode root = component.path("source_root");
            if (root.isMissingNode()) {
                continue;
            }
            if (!root.isTextual()) {
                throw new InvalidCompositionPlanException(PlanViolation.EVALUATION_INVALID);
            }
            final String id = component.path("component_id").textValue();
            if (id != null) {
                roots.put(id, root.textValue());
            }
        }
        return roots;
    }

    private static Map<String, List<String>> dependsOn(final JsonNode components) {
        if (!components.isArray()) {
            return Map.of();
        }
        final Map<String, List<String>> depends = new LinkedHashMap<>();
        for (final JsonNode component : components) {
            final JsonNode depNode = component.path("depends_on");
            if (depNode.isMissingNode()) {
                continue;
            }
            if (!depNode.isArray()) {
                throw new InvalidCompositionPlanException(PlanViolation.EVALUATION_INVALID);
            }
            final String id = component.path("component_id").textValue();
            if (id != null) {
                depends.put(id, dependencyIds(depNode));
            }
        }
        return depends;
    }

    // Extracted so the list allocation is not inside the loop above (PMD AvoidInstantiatingObjectsInLoops):
    // each dependency list is still built once per component, which this reader genuinely needs.
    private static List<String> dependencyIds(final JsonNode depNode) {
        final List<String> list = new ArrayList<>();
        for (final JsonNode item : depNode) {
            if (!item.isTextual()) {
                throw new InvalidCompositionPlanException(PlanViolation.EVALUATION_INVALID);
            }
            list.add(item.textValue());
        }
        return list;
    }

    private static JsonNode parse(final byte[] bytes) {
        final JsonNode root;
        try {
            root = JSON.readTree(bytes);
        } catch (IOException ex) {
            throw new InvalidCompositionPlanException(PlanViolation.EVALUATION_INVALID, ex);
        }
        if (root == null || !root.isObject()) {
            throw new InvalidCompositionPlanException(PlanViolation.EVALUATION_INVALID);
        }
        final JsonNode version = root.get("composition_version");
        if (version == null || !version.isInt() || version.intValue() != COMPOSITION_VERSION) {
            throw new InvalidCompositionPlanException(PlanViolation.EVALUATION_INVALID);
        }
        return root;
    }

    private static List<String> componentIds(final JsonNode components) {
        if (components.isMissingNode()) {
            return List.of();
        }
        if (!components.isArray()) {
            throw new InvalidCompositionPlanException(PlanViolation.EVALUATION_INVALID);
        }
        final List<String> ids = new ArrayList<>();
        for (final JsonNode component : components) {
            final JsonNode id = component.path("component_id");
            if (!component.isObject() || !id.isTextual()) {
                throw new InvalidCompositionPlanException(PlanViolation.EVALUATION_INVALID);
            }
            ids.add(id.textValue());
        }
        return ids;
    }

    private static List<String> texts(final JsonNode array) {
        if (!array.isArray()) {
            throw new InvalidCompositionPlanException(PlanViolation.EVALUATION_INVALID);
        }
        final List<String> values = new ArrayList<>();
        for (final JsonNode value : array) {
            if (!value.isTextual()) {
                throw new InvalidCompositionPlanException(PlanViolation.EVALUATION_INVALID);
            }
            values.add(value.textValue());
        }
        return values;
    }
}
