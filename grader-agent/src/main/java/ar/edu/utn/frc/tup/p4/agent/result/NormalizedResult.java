package ar.edu.utn.frc.tup.p4.agent.result;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Everything that scores: compilation, suites, tests and, for a per-component job, each component's own outcome.
 *
 * @param compilation whether the code compiled; {@code OK} if at least one selected component compiled
 * @param suites      suites in runner order
 * @param tests       tests in suite order, then by class and method
 * @param components  each selected component's own outcome; empty (left off the wire) outside schema version 3
 */
public record NormalizedResult(Compilation compilation, List<NormalizedSuite> suites, List<NormalizedTest> tests,
                               @JsonInclude(JsonInclude.Include.NON_EMPTY) List<ComponentOutcome> components) {

    /** Keeps immutable copies of the lists. */
    public NormalizedResult {
        Objects.requireNonNull(compilation, "compilation");
        suites = List.copyOf(suites);
        tests = List.copyOf(tests);
        components = List.copyOf(components);
    }

    /**
     * A schema-version 1 or 2 result: no per-component outcomes.
     *
     * @param compiled whether the code compiled
     * @param suiteList suites in runner order
     * @param testList tests in suite order, then by class and method
     */
    public NormalizedResult(Compilation compiled, List<NormalizedSuite> suiteList, List<NormalizedTest> testList) {
        this(compiled, suiteList, testList, List.of());
    }

    /**
     * The same result with every suite tagged with the component the manifest gave it.
     *
     * @param suiteComponents suite id to component id, from the manifest
     * @return a copy whose suites carry {@code component_id}
     */
    public NormalizedResult withComponents(Map<String, String> suiteComponents) {
        return new NormalizedResult(compilation, suites.stream()
                .map(suite -> new NormalizedSuite(suite.id(), suite.status(), suite.discovered(),
                        suiteComponents.get(suite.id())))
                .toList(), tests, components);
    }
}
