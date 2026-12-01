package ar.edu.utn.frc.tup.p4.agent.normalize;

import ar.edu.utn.frc.tup.p4.agent.result.Compilation;
import ar.edu.utn.frc.tup.p4.agent.result.CompilationState;
import ar.edu.utn.frc.tup.p4.agent.result.NormalizedResult;
import ar.edu.utn.frc.tup.p4.agent.result.NormalizedSuite;
import ar.edu.utn.frc.tup.p4.agent.result.NormalizedTest;
import ar.edu.utn.frc.tup.p4.agent.result.SuiteState;
import ar.edu.utn.frc.tup.p4.agent.result.TestRef;
import ar.edu.utn.frc.tup.p4.agent.result.TestStatus;
import ar.edu.utn.frc.tup.p4.runner.suites.SuiteSpec;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Turns the test results of a report into the suites the manifest selected. Both report readers share it, so the
 * selection rule of a suite ({@code select.classes} and {@code select.methods}) is written once.
 */
final class SuiteSelection {

    private SuiteSelection() {
    }

    /**
     * Selects the configured suites out of the results of a report.
     *
     * @param results status of every test the report carried, keyed by class and method
     * @param suites  suites the manifest selected
     * @return compilation, suites and tests, in the order of the manifest
     * @throws IllegalArgumentException when a suite selects a test the report does not carry
     */
    static NormalizedResult select(Map<TestRef, TestStatus> results, List<SuiteSpec> suites) {
        List<NormalizedSuite> selected = new ArrayList<>();
        List<NormalizedTest> tests = new ArrayList<>();
        for (SuiteSpec suite : suites) {
            List<TestRef> refs = results.keySet().stream().filter(ref -> suite.classes().contains(ref.className()))
                    .filter(ref -> suite.methods().isEmpty() || suite.methods().contains(ref.methodName())).toList();
            if (refs.isEmpty() || !refs.stream().map(TestRef::className).toList().containsAll(suite.classes())
                    || !refs.stream().map(TestRef::methodName).toList().containsAll(suite.methods())) {
                throw new SuiteSelectionException("suite '" + suite.id() + "' selects tests the run did not report: "
                        + String.join(", ", unreported(suite, results.keySet(), refs)));
            }
            selected.add(new NormalizedSuite(suite.id(), SuiteState.COMPLETED, refs));
            refs.forEach(ref -> tests.add(new NormalizedTest(suite.id(), ref, List.of(), results.get(ref))));
        }
        return new NormalizedResult(new Compilation(CompilationState.OK), selected, tests);
    }

    /**
     * Names what a suite selects and the run did not report: the missing classes, then each missing method as
     * {@code Class#method} for the selected classes that did run. Only manifest text, never report text.
     *
     * @param suite    the suite that failed
     * @param reported every test the report carried
     * @param refs     the tests of the report the suite matched
     * @return the missing classes and methods, in the order of the manifest
     */
    private static List<String> unreported(SuiteSpec suite, Set<TestRef> reported, List<TestRef> refs) {
        Set<String> classes = reported.stream().map(TestRef::className).collect(Collectors.toSet());
        Set<String> methods = refs.stream().map(TestRef::methodName).collect(Collectors.toSet());
        List<String> missing = new ArrayList<>(suite.classes().stream()
                .filter(name -> !classes.contains(name)).toList());
        suite.classes().stream().filter(classes::contains).forEach(name -> suite.methods().stream()
                .filter(method -> !methods.contains(method)).forEach(method -> missing.add(name + "#" + method)));
        return missing.isEmpty() ? suite.classes() : missing;
    }
}
