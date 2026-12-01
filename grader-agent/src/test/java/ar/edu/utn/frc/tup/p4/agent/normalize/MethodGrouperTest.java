package ar.edu.utn.frc.tup.p4.agent.normalize;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.p4.agent.result.NormalizedTest;
import ar.edu.utn.frc.tup.p4.agent.result.TestRef;
import ar.edu.utn.frc.tup.p4.agent.result.TestStatus;
import ar.edu.utn.frc.tup.p4.runner.result.Invocation;
import ar.edu.utn.frc.tup.p4.runner.result.InvocationStatus;
import ar.edu.utn.frc.tup.p4.runner.result.TestId;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/** A test is a method; it passes only if every invocation passed (D6). */
class MethodGrouperTest {

    static Stream<Arguments> precedence() {
        InvocationStatus p = InvocationStatus.PASSED;
        InvocationStatus f = InvocationStatus.FAILED;
        InvocationStatus e = InvocationStatus.ERROR;
        InvocationStatus s = InvocationStatus.SKIPPED;
        return Stream.of(
                Arguments.of(List.of(p), TestStatus.PASSED),
                Arguments.of(List.of(p, p, p), TestStatus.PASSED),
                Arguments.of(List.of(p, f), TestStatus.FAILED),
                Arguments.of(List.of(p, s), TestStatus.SKIPPED),
                Arguments.of(List.of(s, s), TestStatus.SKIPPED),
                Arguments.of(List.of(s, f), TestStatus.FAILED),
                Arguments.of(List.of(f, e), TestStatus.ERROR),
                Arguments.of(List.of(p, s, f, e), TestStatus.ERROR));
    }

    @ParameterizedTest
    @MethodSource("precedence")
    void theWorstInvocationDecides(List<InvocationStatus> statuses, TestStatus expected) {
        assertThat(MethodGrouper.aggregate(statuses)).isEqualTo(expected);
    }

    @Test
    void invocationsOfOneMethodBecomeOneTestWithTheUnionOfSortedTags() {
        TestId id = new TestId("p.T", "m");
        List<NormalizedTest> tests = MethodGrouper.group(List.of(
                new Invocation("s", id, List.of("slow", "b"), InvocationStatus.PASSED),
                new Invocation("s", id, List.of("a", "slow"), InvocationStatus.FAILED)));

        assertThat(tests).containsExactly(
                new NormalizedTest("s", new TestRef("p.T", "m"), List.of("a", "b", "slow"), TestStatus.FAILED));
    }

    @Test
    void sameMethodInTwoSuitesStaysSeparate() {
        TestId id = new TestId("p.T", "m");
        List<NormalizedTest> tests = MethodGrouper.group(List.of(
                new Invocation("one", id, List.of(), InvocationStatus.PASSED),
                new Invocation("two", id, List.of(), InvocationStatus.FAILED)));

        assertThat(tests).extracting(NormalizedTest::suite, NormalizedTest::status).containsExactlyInAnyOrder(
                org.assertj.core.groups.Tuple.tuple("one", TestStatus.PASSED),
                org.assertj.core.groups.Tuple.tuple("two", TestStatus.FAILED));
    }
}
