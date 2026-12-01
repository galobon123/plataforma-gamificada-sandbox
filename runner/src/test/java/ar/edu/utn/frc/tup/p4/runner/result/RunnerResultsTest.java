package ar.edu.utn.frc.tup.p4.runner.result;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Invariants of the runner's result: what the runner may report and what it can never contradict.
 */
class RunnerResultsTest {

    private static final TestId ADD = new TestId("fixture.AddTest", "adds");

    private static SuiteResult suite(String id, TestId... discovered) {
        return new SuiteResult(id, SuiteStatus.COMPLETED, List.of(discovered));
    }

    private static Invocation passed(String suite, TestId test) {
        return new Invocation(suite, test, List.of(), InvocationStatus.PASSED);
    }

    @Test
    void aCompiledRunReportsItsSuitesAndInvocations() {
        RunnerResults results = new RunnerResults(
                CompilationStatus.OK, List.of(suite("a", ADD)), List.of(passed("a", ADD)));

        assertThat(results.compilation()).isEqualTo(CompilationStatus.OK);
        assertThat(results.suites()).hasSize(1);
        assertThat(results.invocations()).hasSize(1);
    }

    @Test
    void aFailedCompilationWithNothingExecutedIsValid() {
        RunnerResults results = new RunnerResults(CompilationStatus.FAILED, List.of(), List.of());

        assertThat(results.compilation()).isEqualTo(CompilationStatus.FAILED);
        assertThat(results.suites()).isEmpty();
    }

    @Test
    void aFailedCompilationCanReportAValidClosedReason() {
        RunnerResults results = new RunnerResults(
                CompilationStatus.FAILED, "project_too_large", List.of(), List.of());
        assertThat(results.compilation()).isEqualTo(CompilationStatus.FAILED);
        assertThat(results.compilationReason()).isEqualTo("project_too_large");
    }

    @Test
    void anOkCompilationCannotReportAReason() {
        assertThatThrownBy(() -> new RunnerResults(
                CompilationStatus.OK, "rejected", List.of(), List.of()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("compilation OK must not report a reason");
    }

    @Test
    void aFailedCompilationRejectsUnknownReason() {
        assertThatThrownBy(() -> new RunnerResults(
                CompilationStatus.FAILED, "unknown_reason", List.of(), List.of()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("unknown compilation reason");
    }

    @Test
    void aFailedCompilationCannotReportSuites() {
        assertThatThrownBy(() -> new RunnerResults(CompilationStatus.FAILED, List.of(suite("a")), List.of()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("compilation FAILED");
    }

    @Test
    void anInvocationMustBelongToADeclaredSuite() {
        assertThatThrownBy(() -> new RunnerResults(
                CompilationStatus.OK, List.of(suite("a", ADD)), List.of(passed("ghost", ADD))))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("ghost");
    }

    @Test
    void anInvocationMustBeOfADiscoveredTest() {
        TestId notDiscovered = new TestId("fixture.AddTest", "sneaky");

        assertThatThrownBy(() -> new RunnerResults(
                CompilationStatus.OK, List.of(suite("a", ADD)), List.of(passed("a", notDiscovered))))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("not discovered");
    }

    @Test
    void suiteIdsAreUnique() {
        assertThatThrownBy(() -> new RunnerResults(
                CompilationStatus.OK, List.of(suite("a", ADD), suite("a", ADD)), List.of()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("duplicate suite");
    }

    @Test
    void aSuiteCannotDiscoverTheSameTestTwice() {
        assertThatThrownBy(() -> suite("a", ADD, ADD))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("twice");
    }

    @Test
    void aTestIdNeedsAClassAndAMethod() {
        assertThatThrownBy(() -> new TestId(" ", "m")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new TestId("C", "")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new TestId(null, "m")).isInstanceOf(NullPointerException.class);
    }

    @Test
    void aSuiteNeedsANonBlankId() {
        assertThatThrownBy(() -> suite(" ")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void tagsMayBeEmptyButNeverNull() {
        Invocation untagged = new Invocation("a", ADD, List.of(), InvocationStatus.PASSED);
        assertThat(untagged.tags()).isEmpty();

        List<String> withNull = new ArrayList<>();
        withNull.add(null);
        assertThatThrownBy(() -> new Invocation("a", ADD, withNull, InvocationStatus.PASSED))
                .isInstanceOf(NullPointerException.class);
    }

    @Test
    void theResultKeepsItsOwnCopyOfTheLists() {
        List<SuiteResult> suites = new ArrayList<>(List.of(suite("a", ADD)));
        List<Invocation> invocations = new ArrayList<>(List.of(passed("a", ADD)));
        RunnerResults results = new RunnerResults(CompilationStatus.OK, suites, invocations);

        suites.clear();
        invocations.clear();

        assertThat(results.suites()).hasSize(1);
        assertThat(results.invocations()).hasSize(1);
        assertThatThrownBy(() -> results.suites().clear()).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> results.invocations().clear()).isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void aFailedCompilationCannotReportInvocationsEither() {
        assertThatThrownBy(() -> new RunnerResults(CompilationStatus.FAILED, List.of(), List.of(passed("a", ADD))))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("compilation FAILED");
    }

    @Test
    void aMissingListIsRejectedNamingTheField() {
        assertThatThrownBy(() -> new RunnerResults(CompilationStatus.OK, null, List.of()))
                .isInstanceOf(NullPointerException.class).hasMessageContaining("suites");
        assertThatThrownBy(() -> new RunnerResults(CompilationStatus.OK, List.of(), null))
                .isInstanceOf(NullPointerException.class).hasMessageContaining("invocations");
        assertThatThrownBy(() -> new SuiteResult("a", SuiteStatus.COMPLETED, null))
                .isInstanceOf(NullPointerException.class).hasMessageContaining("discovered");
        assertThatThrownBy(() -> new Invocation("a", ADD, null, InvocationStatus.PASSED))
                .isInstanceOf(NullPointerException.class).hasMessageContaining("tags");
    }

    @Test
    void anInvocationNeedsANonBlankSuite() {
        assertThatThrownBy(() -> new Invocation(" ", ADD, List.of(), InvocationStatus.PASSED))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("suite");
    }

    @Test
    void aNestedClassIsIdentifiedByItsBinaryName() {
        TestId nested = new TestId("fixture.Outer$Inner", "works");

        RunnerResults results = new RunnerResults(
                CompilationStatus.OK, List.of(suite("a", nested)), List.of(passed("a", nested)));

        assertThat(results.invocations().get(0).test().className()).isEqualTo("fixture.Outer$Inner");
    }

    @Test
    void everyInvocationOfADynamicOrRepeatedTestIsReportedUnderItsDeclaringMethod() {
        TestId factory = new TestId("fixture.DynamicTest", "squares");
        Invocation first = new Invocation("a", factory, List.of(), InvocationStatus.PASSED);
        Invocation second = new Invocation("a", factory, List.of(), InvocationStatus.FAILED);

        RunnerResults results = new RunnerResults(
                CompilationStatus.OK, List.of(suite("a", factory)), List.of(first, second));

        assertThat(results.invocations()).containsExactly(first, second);
    }

    @Test
    void aCompletedSuiteMustReportEveryTestItDiscovered() {
        TestId other = new TestId("fixture.AddTest", "other");

        assertThatThrownBy(() -> new RunnerResults(
                CompilationStatus.OK, List.of(suite("a", ADD, other)), List.of(passed("a", ADD))))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("completed")
                .hasMessageContaining("other");
    }

    @Test
    void aCompletedSuiteThatDiscoveredTestsButReportedNoneIsRejected() {
        assertThatThrownBy(() -> new RunnerResults(
                CompilationStatus.OK, List.of(suite("a", ADD)), List.of()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("completed");
    }

    @Test
    void aSkippedTestCountsAsReported() {
        Invocation skipped = new Invocation("a", ADD, List.of(), InvocationStatus.SKIPPED);

        RunnerResults results = new RunnerResults(
                CompilationStatus.OK, List.of(suite("a", ADD)), List.of(skipped));

        assertThat(results.invocations()).containsExactly(skipped);
    }

    @Test
    void aSuiteThatTimedOutOrRanOutOfMemoryMayReportOnlySomeOfItsTests() {
        TestId other = new TestId("fixture.AddTest", "other");
        for (SuiteStatus status : List.of(SuiteStatus.TIMEOUT, SuiteStatus.OOM, SuiteStatus.ERROR)) {
            SuiteResult partial = new SuiteResult("a", status, List.of(ADD, other));

            RunnerResults results = new RunnerResults(
                    CompilationStatus.OK, List.of(partial), List.of(passed("a", ADD)));

            assertThat(results.invocations()).as(status.name()).hasSize(1);
        }
    }
}
