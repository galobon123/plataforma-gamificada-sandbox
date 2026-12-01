package ar.edu.utn.frc.tup.p4.grading.domain.manifest;

import ar.edu.utn.frc.tup.p4.grading.domain.composition.CompositionPlan;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Protocol-B manifest of one grading job (HU-3.1-T3, composition-per-component.md). Immutable; the constructor
 * enforces the contract rules of spec §3, so an instance is always servable.
 *
 * @param jobId decimal {@code grading_job.job_id} as a string (M2)
 * @param runner image and limits, null for a v3 manifest
 * @param material tarball paths and tests subtree
 * @param suites runner-shaped suites, 1..100, in grading.yml order
 * @param result relative path of the result endpoint
 * @param composition components and selection, null for a v1 manifest and null in a v3 manifest
 * @param components components of a schema_version 3 manifest, null otherwise; mutually exclusive with composition
 */
public record GradingManifest(String jobId, RunnerSpec runner, ManifestMaterial material,
                              List<ManifestSuite> suites, String result, ManifestComposition composition,
                              List<ManifestComponentSpec> components) {

    /** The schema version of a manifest without composition. */
    public static final int SCHEMA_VERSION = 1;

    /** The schema version of a manifest with composition. */
    public static final int COMPOSITION_SCHEMA_VERSION = 2;

    /** The schema version of a manifest with components. */
    public static final int COMPONENT_SCHEMA_VERSION = 3;

    /** Overlay mode of v1: a hidden test overwrites a student file at the same path. */
    public static final String OVERLAY = "TESTS_OVERRIDE_SOURCE";

    /** Most suites one manifest carries. */
    public static final int MAX_SUITES = 100;

    /** Most bytes of a protocol-B manifest (agent cap, 320 KiB). */
    public static final int MAX_BYTES = 320 * 1024;

    /** Most bytes of the runner suites file (runner cap, 256 KiB). */
    public static final int MAX_SUITES_BYTES = 256 * 1024;

    /**
     * Seconds the agent adds to a container's {@code timeout_sec} before it kills that container: 20 s of startup
     * (tar extraction and compilation) plus 10 s of kill margin (its {@code RunnerContainer.STARTUP_ALLOWANCE} and
     * {@code KILL_MARGIN}). The agent applies it to every container, supervised runtimes included: their own
     * 63 s backstop (images/common/supervisor.sh) always ends inside that deadline.
     */
    public static final int CONTAINER_ALLOWANCE_SEC = 30;

    /** Largest run budget, the same nine digits the watchdog accepts for a configured {@code timeoutSec}. */
    public static final int MAX_RUN_BUDGET_SEC = 999_999_999;

    /** A decimal job id. */
    private static final Pattern JOB_ID = Pattern.compile("[0-9]+");

    /**
     * A v1 manifest: no composition.
     *
     * @param job decimal {@code grading_job.job_id} as a string
     * @param runnerSpec image and limits
     * @param materialSpec tarball paths and tests subtree
     * @param suiteList runner-shaped suites, 1..100
     * @param resultPath relative path of the result endpoint
     */
    public GradingManifest(final String job, final RunnerSpec runnerSpec, final ManifestMaterial materialSpec,
                           final List<ManifestSuite> suiteList, final String resultPath) {
        this(job, runnerSpec, materialSpec, suiteList, resultPath, null, null);
    }

    /**
     * Validates the job id, the suite count and that every path stays under the job prefix (M7). A manifest
     * with a composition must pass the composition plan rules; one without may not carry a suite component.
     */
    public GradingManifest {
        if (jobId == null || !JOB_ID.matcher(jobId).matches()) {
            throw new IllegalArgumentException("job_id must be a decimal grading_job id, got " + jobId);
        }
        if (components == null) {
            Objects.requireNonNull(runner, "runner");
        } else if (runner != null) {
            throw new IllegalArgumentException("a v3 manifest (components present) must not have a root runner, got "
                    + runner);
        }
        if (composition != null && components != null) {
            throw new IllegalArgumentException("a manifest cannot carry both a v2 composition and v3 components");
        }
        Objects.requireNonNull(material, "material");
        Objects.requireNonNull(suites, "suites");
        if (suites.isEmpty() || suites.size() > MAX_SUITES) {
            throw new IllegalArgumentException("suites must hold 1.." + MAX_SUITES + " entries, got " + suites.size());
        }
        suites = List.copyOf(suites);
        final Set<String> seen = new HashSet<>();
        for (final ManifestSuite suite : suites) {
            if (!seen.add(suite.id().toLowerCase(Locale.ROOT))) {
                throw new IllegalArgumentException("suites[].id duplicate ignoring case: '" + suite.id() + "'");
            }
        }
        if (components != null) {
            components = List.copyOf(components);
        }
        final String prefix = pathPrefix(jobId);
        requireUnder(material.source(), prefix, "material.source");
        requireUnder(material.tests(), prefix, "material.tests");
        requireUnder(result, prefix, "result");
        if (components != null) {
            checkComponents(components, suites);
        } else {
            checkComposition(composition, suites);
        }
    }

    /**
     * @param jobId decimal job id
     * @return the prefix every path of that job's manifest starts with
     */
    public static String pathPrefix(final String jobId) {
        return "/grading-jobs/" + jobId + "/";
    }

    /**
     * @return {@value #COMPONENT_SCHEMA_VERSION} with components, {@value #COMPOSITION_SCHEMA_VERSION} with a
     *         composition, otherwise {@value #SCHEMA_VERSION}
     */
    public int schemaVersion() {
        if (components != null) {
            return COMPONENT_SCHEMA_VERSION;
        }
        return composition == null ? SCHEMA_VERSION : COMPOSITION_SCHEMA_VERSION;
    }

    /**
     * The longest a run of this manifest may take, for the RUNNING watchdog (#747). The agent grades the selected
     * components of a v3 manifest serially, one container each, and kills a container after its
     * {@code timeout_sec} plus {@value #CONTAINER_ALLOWANCE_SEC} seconds, so the run lasts at most the sum of
     * those deadlines. A v1 or v2 manifest runs one container under the job's own timeout: it has no budget.
     *
     * @return seconds, capped at {@value #MAX_RUN_BUDGET_SEC}, or null for a manifest without components or
     *         without a selected one
     */
    public Integer runBudgetSeconds() {
        if (components == null) {
            return null;
        }
        return runBudgetOf(components.stream()
                .filter(component -> component.runner() != null)
                .map(component -> component.runner().limits().timeoutSec())
                .toList());
    }

    /**
     * The one place the run budget is summed, shared by the manifest and by whoever needs the budget before the
     * manifest exists (the dispatch, to size the job token): {@code timeout_sec + }{@value #CONTAINER_ALLOWANCE_SEC}
     * per graded component, capped at {@value #MAX_RUN_BUDGET_SEC}.
     *
     * @param timeoutSecs the {@code timeout_sec} of each graded component
     * @return seconds, or null when there is no graded component
     */
    public static Integer runBudgetOf(final Collection<Integer> timeoutSecs) {
        final long total = timeoutSecs.stream()
                .mapToLong(timeoutSec -> (long) timeoutSec + CONTAINER_ALLOWANCE_SEC)
                .sum();
        return total == 0 ? null : (int) Math.min(total, MAX_RUN_BUDGET_SEC);
    }

    /**
     * @return always {@value #OVERLAY}
     */
    public String overlay() {
        return OVERLAY;
    }

    private static void checkComponents(final List<ManifestComponentSpec> components,
                                        final List<ManifestSuite> suites) {
        final List<String> declaredIds = components.stream().map(ManifestComponentSpec::componentId).toList();
        final List<String> selectedIds = components.stream()
                .filter(c -> c.runner() != null)
                .map(ManifestComponentSpec::componentId)
                .toList();
        final Map<String, String> suiteToComponent = new LinkedHashMap<>();
        for (final ManifestSuite suite : suites) {
            if (suite.componentId() == null) {
                throw new IllegalArgumentException("suites[].component_id is required in a per-component manifest,"
                        + " missing in suite '" + suite.id() + "'");
            }
            suiteToComponent.put(suite.id(), suite.componentId());
        }
        CompositionPlan.of(declaredIds, selectedIds, suiteToComponent);
    }

    // The composition plan owns the rules (unknown or support component, selected component without suite);
    // here only the manifest-specific part is added: every suite must be tagged, and a v1 manifest has no tags.
    private static void checkComposition(final ManifestComposition composition, final List<ManifestSuite> suites) {
        if (composition == null) {
            for (final ManifestSuite suite : suites) {
                if (suite.componentId() != null) {
                    throw new IllegalArgumentException("suites[].component_id needs a composition, in suite '"
                            + suite.id() + "'");
                }
            }
            return;
        }
        final Map<String, String> suiteToComponent = new LinkedHashMap<>();
        for (final ManifestSuite suite : suites) {
            if (suite.componentId() == null) {
                throw new IllegalArgumentException("suites[].component_id is required in a composition manifest,"
                        + " missing in suite '" + suite.id() + "'");
            }
            suiteToComponent.put(suite.id(), suite.componentId());
        }
        CompositionPlan.of(composition.components(), composition.selectedComponents(), suiteToComponent);
    }

    private static void requireUnder(final String path, final String prefix, final String field) {
        if (path == null || !path.startsWith(prefix)) {
            throw new IllegalArgumentException(field + " must start with " + prefix + ", got " + path);
        }
    }
}
