package ar.edu.utn.frc.tup.p4.agent;

import org.junit.platform.engine.TestExecutionResult;
import org.junit.platform.launcher.TestExecutionListener;
import org.junit.platform.launcher.TestIdentifier;
import org.junit.platform.launcher.TestPlan;

import java.util.concurrent.atomic.AtomicInteger;

/**
 * Prints how many tests were skipped when the module's run ends (issue #556). Off Linux the
 * {@code @EnabledOnOs(OS.LINUX)} tests and the opt-in container test are skipped and {@code verify} still
 * ends green; this line makes it visible. Registered through {@code META-INF/services}; it only prints.
 */
public final class SkippedTestsListener implements TestExecutionListener {

    private static final String MODULE = "grader-agent";

    private final AtomicInteger skipped = new AtomicInteger();
    private TestPlan plan;

    @Override
    public void testPlanExecutionStarted(TestPlan testPlan) {
        this.plan = testPlan;
    }

    @Override
    public void executionSkipped(TestIdentifier identifier, String reason) {
        // A skipped class or method reports once for the whole subtree: count its tests.
        skipped.addAndGet(identifier.isTest() ? 1 : (int) plan.getDescendants(identifier).stream()
                .filter(TestIdentifier::isTest).count());
    }

    @Override
    public void executionFinished(TestIdentifier identifier, TestExecutionResult result) {
        if (identifier.isTest() && result.getStatus() == TestExecutionResult.Status.ABORTED) {
            skipped.incrementAndGet();
        }
    }

    @Override
    public void testPlanExecutionFinished(TestPlan testPlan) {
        int count = skipped.get();
        if (count > 0) {
            long total = testPlan.countTestIdentifiers(TestIdentifier::isTest);
            System.out.println("[skipped-tests] " + MODULE + ": " + count + " saltados (de " + total
                    + ") - correr en Linux, ver COMMANDS.md seccion 9");
        }
    }
}
