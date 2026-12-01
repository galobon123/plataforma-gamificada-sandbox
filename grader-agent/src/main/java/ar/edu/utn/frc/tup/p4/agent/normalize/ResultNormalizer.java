package ar.edu.utn.frc.tup.p4.agent.normalize;

import ar.edu.utn.frc.tup.p4.agent.result.Compilation;
import ar.edu.utn.frc.tup.p4.agent.result.CompilationState;
import ar.edu.utn.frc.tup.p4.agent.result.NormalizedResult;
import ar.edu.utn.frc.tup.p4.agent.result.NormalizedSuite;
import ar.edu.utn.frc.tup.p4.agent.result.NormalizedTest;
import ar.edu.utn.frc.tup.p4.agent.result.SuiteState;
import ar.edu.utn.frc.tup.p4.agent.result.TestRef;
import ar.edu.utn.frc.tup.p4.agent.result.TestStatus;
import ar.edu.utn.frc.tup.p4.runner.result.CompilationStatus;
import ar.edu.utn.frc.tup.p4.runner.result.RunnerResults;
import ar.edu.utn.frc.tup.p4.runner.result.SuiteResult;
import ar.edu.utn.frc.tup.p4.runner.result.SuiteStatus;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Turns the runner's results into the agent's normalized result (T2, T3). */
public final class ResultNormalizer {

    /** Order of discovered tests: class, then method. */
    private final Comparator<TestRef> refOrder;

    /** Creates a normalizer. */
    public ResultNormalizer() {
        refOrder = Comparator.comparing(TestRef::className).thenComparing(TestRef::methodName);
    }

    /**
     * Normalizes the results.
     *
     * @param results what the runner reported, already validated
     * @return compilation, suites and tests, in the order of D14
     */
    public NormalizedResult normalize(RunnerResults results) {
        Map<String, Integer> position = new HashMap<>();
        Set<String> errorSuites = new HashSet<>();
        List<NormalizedSuite> suites = results.suites().stream().map(this::toSuite).toList();
        for (int index = 0; index < suites.size(); index++) {
            NormalizedSuite suite = suites.get(index);
            position.put(suite.id(), index);
            if (suite.status() == SuiteState.ERROR) {
                errorSuites.add(suite.id());
            }
        }
        // An ERROR suite scores zero (runner contract, section 7): a method
        // that would pass there is left out and scored NOT_RUN. TIMEOUT and
        // OOM keep what the runner reported: it only reports finished
        // methods, so a method cut by the limit is already absent (D6).
        List<NormalizedTest> tests = MethodGrouper.group(results.invocations()).stream()
                .filter(test -> !(errorSuites.contains(test.suite()) && test.status() == TestStatus.PASSED))
                .sorted(Comparator.comparing((NormalizedTest test) -> position.get(test.suite()))
                        .thenComparing(test -> test.test().className())
                        .thenComparing(test -> test.test().methodName()))
                .toList();
        return new NormalizedResult(toCompilation(results), suites, tests);
    }

    private NormalizedSuite toSuite(SuiteResult suite) {
        List<TestRef> discovered = suite.discovered().stream()
                .map(test -> new TestRef(test.className(), test.methodName()))
                .sorted(refOrder)
                .toList();
        return new NormalizedSuite(suite.id(), toState(suite.status()), discovered);
    }

    private static SuiteState toState(SuiteStatus status) {
        return switch (status) {
            case COMPLETED -> SuiteState.COMPLETED;
            case TIMEOUT -> SuiteState.TIMEOUT;
            case OOM -> SuiteState.OOM;
            case ERROR -> SuiteState.ERROR;
        };
    }

    private static Compilation toCompilation(RunnerResults results) {
        CompilationStatus status = results.compilation();
        CompilationState state = status == CompilationStatus.OK ? CompilationState.OK : CompilationState.FAILED;
        return new Compilation(state, results.compilationReason());
    }
}
