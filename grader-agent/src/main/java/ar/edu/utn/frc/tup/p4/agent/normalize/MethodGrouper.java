package ar.edu.utn.frc.tup.p4.agent.normalize;

import ar.edu.utn.frc.tup.p4.agent.result.NormalizedTest;
import ar.edu.utn.frc.tup.p4.agent.result.TestRef;
import ar.edu.utn.frc.tup.p4.agent.result.TestStatus;
import ar.edu.utn.frc.tup.p4.runner.result.Invocation;
import ar.edu.utn.frc.tup.p4.runner.result.InvocationStatus;
import java.util.Comparator;
import java.util.List;
import java.util.TreeMap;
import java.util.stream.Collectors;

/** Groups invocations into one test per method with the strict rule (D6). */
final class MethodGrouper {

    /** From least to most severe: the worst invocation decides. */
    private static final List<TestStatus> SEVERITY =
            List.of(TestStatus.PASSED, TestStatus.SKIPPED, TestStatus.FAILED, TestStatus.ERROR);

    /** Order of the groups: suite, class, method. */
    private static final Comparator<MethodKey> ORDER = Comparator.comparing(MethodKey::suite)
            .thenComparing(MethodKey::className)
            .thenComparing(MethodKey::methodName);

    private MethodGrouper() {
    }

    /**
     * One test per {@code (suite, class, method)}.
     *
     * @param invocations the runner's records
     * @return tests sorted by suite, class and method
     */
    static List<NormalizedTest> group(List<Invocation> invocations) {
        return invocations.stream()
                .collect(Collectors.groupingBy(MethodGrouper::keyOf, () -> new TreeMap<>(ORDER),
                        Collectors.toList()))
                .entrySet().stream()
                .map(entry -> toTest(entry.getKey(), entry.getValue()))
                .toList();
    }

    /**
     * The worst status wins: ERROR, then FAILED, then SKIPPED, then PASSED.
     *
     * @param statuses the statuses of one method's invocations
     * @return the method's status
     */
    static TestStatus aggregate(List<InvocationStatus> statuses) {
        TestStatus worst = TestStatus.PASSED;
        for (InvocationStatus status : statuses) {
            TestStatus current = toTestStatus(status);
            if (rank(current) > rank(worst)) {
                worst = current;
            }
        }
        return worst;
    }

    private static NormalizedTest toTest(MethodKey key, List<Invocation> group) {
        List<String> tags = group.stream()
                .flatMap(invocation -> invocation.tags().stream())
                .distinct()
                .sorted()
                .toList();
        List<InvocationStatus> statuses = group.stream().map(Invocation::status).toList();
        return new NormalizedTest(key.suite(), new TestRef(key.className(), key.methodName()), tags,
                aggregate(statuses));
    }

    private static MethodKey keyOf(Invocation invocation) {
        return new MethodKey(invocation.suite(), invocation.test().className(), invocation.test().methodName());
    }

    private static TestStatus toTestStatus(InvocationStatus status) {
        return switch (status) {
            case PASSED -> TestStatus.PASSED;
            case FAILED -> TestStatus.FAILED;
            case ERROR -> TestStatus.ERROR;
            case SKIPPED -> TestStatus.SKIPPED;
        };
    }

    private static int rank(TestStatus status) {
        return SEVERITY.indexOf(status);
    }

    /**
     * Identity of a test method within a run.
     *
     * @param suite the suite id
     * @param className the test class
     * @param methodName the test method
     */
    private record MethodKey(String suite, String className, String methodName) {
    }
}
