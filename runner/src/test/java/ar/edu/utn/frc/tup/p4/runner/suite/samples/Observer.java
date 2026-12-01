package ar.edu.utn.frc.tup.p4.runner.suite.samples;

import org.junit.platform.engine.TestExecutionResult;
import org.junit.platform.launcher.Launcher;
import org.junit.platform.launcher.LauncherDiscoveryRequest;
import org.junit.platform.launcher.TestExecutionListener;
import org.junit.platform.launcher.TestIdentifier;
import org.junit.platform.launcher.TestPlan;
import org.junit.platform.launcher.core.LauncherDiscoveryRequestBuilder;
import org.junit.platform.launcher.core.LauncherFactory;
import org.junit.platform.engine.discovery.DiscoverySelectors;

public class Observer {
    public static void main(String[] args) throws Exception {
        LauncherDiscoveryRequestBuilder requestBuilder = LauncherDiscoveryRequestBuilder.request();
        requestBuilder.selectors(DiscoverySelectors.selectClass(BeforeAllFailsSample.class));
        LauncherDiscoveryRequest request = requestBuilder.build();
        Launcher launcher = LauncherFactory.create();
        TestPlan testPlan = launcher.discover(request);

        System.out.println("Discovered:");
        for (TestIdentifier root : testPlan.getRoots()) {
            print(testPlan, root, "");
        }

        System.out.println("Executing...");
        launcher.execute(testPlan, new TestExecutionListener() {
            @Override
            public void executionSkipped(TestIdentifier testIdentifier, String reason) {
                System.out.println("SKIPPED: " + testIdentifier.getDisplayName() + " reason: " + reason);
            }
            @Override
            public void executionFinished(TestIdentifier testIdentifier, TestExecutionResult testExecutionResult) {
                System.out.println("FINISHED: " + testIdentifier.getDisplayName() + " status: " + testExecutionResult.getStatus());
            }
        });
    }
    private static void print(TestPlan testPlan, TestIdentifier identifier, String indent) {
        System.out.println(indent + identifier.getDisplayName());
        for (TestIdentifier child : testPlan.getChildren(identifier)) {
            print(testPlan, child, indent + "  ");
        }
    }
}
