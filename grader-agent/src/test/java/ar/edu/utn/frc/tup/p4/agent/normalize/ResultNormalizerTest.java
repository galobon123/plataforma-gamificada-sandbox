package ar.edu.utn.frc.tup.p4.agent.normalize;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.p4.agent.result.CompilationState;
import ar.edu.utn.frc.tup.p4.agent.result.NormalizedResult;
import ar.edu.utn.frc.tup.p4.agent.result.NormalizedSuite;
import ar.edu.utn.frc.tup.p4.agent.result.NormalizedTest;
import ar.edu.utn.frc.tup.p4.agent.result.SuiteState;
import ar.edu.utn.frc.tup.p4.agent.result.TestRef;
import ar.edu.utn.frc.tup.p4.agent.result.TestStatus;
import ar.edu.utn.frc.tup.p4.runner.result.CompilationStatus;
import ar.edu.utn.frc.tup.p4.runner.result.Invocation;
import ar.edu.utn.frc.tup.p4.runner.result.InvocationStatus;
import ar.edu.utn.frc.tup.p4.runner.result.RunnerResults;
import ar.edu.utn.frc.tup.p4.runner.result.SuiteResult;
import ar.edu.utn.frc.tup.p4.runner.result.SuiteStatus;
import ar.edu.utn.frc.tup.p4.runner.result.TestId;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * From the runner's record per invocation to the agent's record per method
 * (D6, D7, D14).
 */
class ResultNormalizerTest {

    private final ResultNormalizer normalizer = new ResultNormalizer();

    @Test
    void theRunnerContractExampleBecomesTheAgentContractExample() {
        TestId adds = new TestId("fixture.AddTest", "adds");
        TestId addsEach = new TestId("fixture.AddTest", "addsEachValue");
        TestId loop = new TestId("fixture.LoopTest", "neverEnds");
        RunnerResults results = new RunnerResults(
                CompilationStatus.OK,
                List.of(new SuiteResult("calculator", SuiteStatus.COMPLETED, List.of(addsEach, adds)),
                        new SuiteResult("slow", SuiteStatus.TIMEOUT, List.of(loop))),
                List.of(new Invocation("calculator", addsEach, List.of(), InvocationStatus.FAILED),
                        new Invocation("calculator", adds, List.of("fast"), InvocationStatus.PASSED),
                        new Invocation("calculator", addsEach, List.of(), InvocationStatus.PASSED)));

        NormalizedResult normalized = normalizer.normalize(results);

        assertThat(normalized.compilation().status()).isEqualTo(CompilationState.OK);
        assertThat(normalized.suites()).containsExactly(
                new NormalizedSuite("calculator", SuiteState.COMPLETED,
                        List.of(new TestRef("fixture.AddTest", "adds"), new TestRef("fixture.AddTest", "addsEachValue"))),
                new NormalizedSuite("slow", SuiteState.TIMEOUT, List.of(new TestRef("fixture.LoopTest", "neverEnds"))));
        assertThat(normalized.tests()).containsExactly(
                new NormalizedTest("calculator", new TestRef("fixture.AddTest", "adds"), List.of("fast"), TestStatus.PASSED),
                new NormalizedTest("calculator", new TestRef("fixture.AddTest", "addsEachValue"), List.of(), TestStatus.FAILED));
    }

    private static RunnerResults suiteWithPassedAndFailed(SuiteStatus status) {
        TestId passed = new TestId("p.ParamTest", "eachValue");
        TestId failed = new TestId("p.ParamTest", "broken");
        return new RunnerResults(
                CompilationStatus.OK,
                List.of(new SuiteResult("s", status, List.of(passed, failed))),
                List.of(new Invocation("s", passed, List.of(), InvocationStatus.PASSED),
                        new Invocation("s", passed, List.of(), InvocationStatus.PASSED),
                        new Invocation("s", passed, List.of(), InvocationStatus.PASSED),
                        new Invocation("s", failed, List.of(), InvocationStatus.FAILED)));
    }

    @Test
    void inAnErrorSuiteNoMethodPassesWhileFailuresStay() {
        assertThat(normalizer.normalize(suiteWithPassedAndFailed(SuiteStatus.ERROR)).tests()).containsExactly(
                new NormalizedTest("s", new TestRef("p.ParamTest", "broken"), List.of(), TestStatus.FAILED));
    }

    @ParameterizedTest
    @EnumSource(value = SuiteStatus.class, names = {"TIMEOUT", "OOM"})
    void inATimedOutOrOomSuiteTheMethodsTheRunnerReportedAreKept(SuiteStatus status) {
        // The runner reports a method only after all its invocations
        // finished (runner contract), so a reported PASSED method is whole.
        assertThat(normalizer.normalize(suiteWithPassedAndFailed(status)).tests()).containsExactly(
                new NormalizedTest("s", new TestRef("p.ParamTest", "broken"), List.of(), TestStatus.FAILED),
                new NormalizedTest("s", new TestRef("p.ParamTest", "eachValue"), List.of(), TestStatus.PASSED));
    }

    @Test
    void aFailedCompilationHasNoSuitesNorTests() {
        NormalizedResult normalized = normalizer.normalize(
                new RunnerResults(CompilationStatus.FAILED, List.of(), List.of()));

        assertThat(normalized.compilation().status()).isEqualTo(CompilationState.FAILED);
        assertThat(normalized.compilation().reason()).isNull();
        assertThat(normalized.suites()).isEmpty();
        assertThat(normalized.tests()).isEmpty();
    }

    @Test
    void aFailedCompilationPropagatesReason() {
        NormalizedResult normalized = normalizer.normalize(
                new RunnerResults(CompilationStatus.FAILED, "rejected", List.of(), List.of()));

        assertThat(normalized.compilation().status()).isEqualTo(CompilationState.FAILED);
        assertThat(normalized.compilation().reason()).isEqualTo("rejected");
    }

    @Test
    void aSuiteThatNeverStartedKeepsAnEmptyDiscoveredList() {
        NormalizedResult normalized = normalizer.normalize(new RunnerResults(
                CompilationStatus.OK, List.of(new SuiteResult("late", SuiteStatus.TIMEOUT, List.of())), List.of()));

        assertThat(normalized.suites()).containsExactly(new NormalizedSuite("late", SuiteState.TIMEOUT, List.of()));
    }

    @Test
    void suitesKeepRunnerOrderAndTestsFollowItThenClassAndMethod() {
        TestId zb = new TestId("z.T", "b");
        TestId za = new TestId("z.T", "a");
        TestId aa = new TestId("a.T", "a");
        RunnerResults results = new RunnerResults(
                CompilationStatus.OK,
                List.of(new SuiteResult("second", SuiteStatus.COMPLETED, List.of(zb, za)),
                        new SuiteResult("first", SuiteStatus.COMPLETED, List.of(aa))),
                List.of(new Invocation("first", aa, List.of(), InvocationStatus.PASSED),
                        new Invocation("second", zb, List.of(), InvocationStatus.PASSED),
                        new Invocation("second", za, List.of(), InvocationStatus.PASSED)));

        NormalizedResult normalized = normalizer.normalize(results);

        assertThat(normalized.suites()).extracting(NormalizedSuite::id).containsExactly("second", "first");
        assertThat(normalized.suites().get(0).discovered())
                .containsExactly(new TestRef("z.T", "a"), new TestRef("z.T", "b"));
        assertThat(normalized.tests()).extracting(t -> t.suite() + ":" + t.test().methodName())
                .containsExactly("second:a", "second:b", "first:a");
    }
}
