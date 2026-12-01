package ar.edu.utn.frc.tup.p4.agent.result;

import java.util.ArrayList;
import java.util.List;

/**
 * Fuses one {@link AgentResult} per selected component into the single result the API receives
 * (contract: docs/app_doc/composition-per-component.md, "Result schema_version 3").
 */
public final class PerComponentResults {

    /** Result version of a per-component job. */
    public static final int PER_COMPONENT_VERSION = 3;

    private PerComponentResults() {
    }

    /**
     * Merges one outcome per selected component into a single result.
     *
     * @param runs     one outcome per selected component, in manifest order; never empty
     * @param evidence combined evidence for the whole job, passed through unchanged
     * @return the merged schema-version 3 result, or a whole-job {@code INFRA_ERROR} if any component is one
     * @throws IllegalArgumentException if runs is empty
     */
    public static AgentResult merge(List<ComponentRun> runs, Evidence evidence) {
        if (runs.isEmpty()) {
            throw new IllegalArgumentException("runs must not be empty");
        }
        for (ComponentRun run : runs) {
            if (run.result().status() == JobStatus.INFRA_ERROR) {
                return AgentResult.infraError(run.result().cause(), evidence);
            }
        }
        List<ComponentOutcome> components = new ArrayList<>();
        List<NormalizedSuite> suites = new ArrayList<>();
        List<NormalizedTest> tests = new ArrayList<>();
        boolean anyCompiled = false;
        for (ComponentRun run : runs) {
            Compilation compilation = compilationOf(run.result());
            components.add(new ComponentOutcome(run.componentId(), run.result().status(), compilation));
            if (compilation.status() == CompilationState.OK) {
                anyCompiled = true;
            }
            if (run.result().scoring() != null) {
                suites.addAll(run.result().scoring().suites());
                tests.addAll(run.result().scoring().tests());
            }
        }
        Compilation rootCompilation = anyCompiled
                ? new Compilation(CompilationState.OK)
                : new Compilation(CompilationState.FAILED, "no selected component compiled");
        NormalizedResult merged = new NormalizedResult(rootCompilation, suites, tests, components);
        return new AgentResult(PER_COMPONENT_VERSION, JobStatus.COMPLETED, null, merged, evidence);
    }

    private static Compilation compilationOf(AgentResult result) {
        if (result.scoring() != null) {
            return result.scoring().compilation();
        }
        return new Compilation(CompilationState.FAILED, result.status().name());
    }
}
