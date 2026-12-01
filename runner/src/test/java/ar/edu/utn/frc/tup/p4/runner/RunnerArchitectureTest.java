package ar.edu.utn.frc.tup.p4.runner;

import ar.edu.utn.frc.tup.p4.runner.cycle.slicea.SliceA;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.lang.ArchRule;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Architecture tests enforcing cycle-free subpackages and proper layering in runner.
 *
 * <p>The runner module contains multiple subpackages handling compilation, workspace
 * staging, cgroup limits, process supervision, and test suite execution. Slices defined
 * by these subpackages must form a directed acyclic graph (no cycles), and subpackages
 * must not reach back into the root runner orchestrator package.</p>
 */
class RunnerArchitectureTest {

    private static final String ROOT = "ar.edu.utn.frc.tup.p4.runner";
    private static final int EXPECTED_MINIMUM_CLASSES = 40;

    private static JavaClasses productionClasses;

    @BeforeAll
    static void setUp() {
        productionClasses = new ClassFileImporter()
                .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
                .importPackages(ROOT);
    }

    @Test
    @DisplayName("Smoke: Production classes under runner are imported and non-empty")
    void runnerProductionClassesMustBeImportedAndNonEmpty() {
        assertThat(productionClasses)
                .as("Runner production classes must be discovered")
                .isNotEmpty();
        assertThat(productionClasses.size())
                .as("Expected at least the canonical core classes in runner")
                .isGreaterThanOrEqualTo(EXPECTED_MINIMUM_CLASSES);
    }

    @Test
    @DisplayName("R1: Subpackages of runner must be free of cycles")
    void runnerSubpackagesMustBeFreeOfCycles() {
        slices().matching(ROOT + ".(*)..")
                .should().beFreeOfCycles()
                .as("Subpackages under runner must not have cyclic dependencies")
                .check(productionClasses);
    }

    @Test
    @DisplayName("R2: Subpackages of runner must not depend on the orchestrator root package")
    void runnerSubpackagesMustNotDependOnOrchestratorRootPackage() {
        noClasses().that().resideInAPackage(ROOT + ".*..")
                .should().dependOnClassesThat().resideInAPackage(ROOT)
                .as("Subpackages under runner must not depend on classes in the root orchestrator package")
                .check(productionClasses);
    }

    @Test
    @DisplayName("Mutation / Error Case: ArchUnit detects and fails on cyclic dependencies")
    void archRuleFailsWhenPackageCycleIsDetected() {
        JavaClasses cyclicClasses = new ClassFileImporter()
                .importPackages(ROOT + ".cycle..");

        ArchRule rule = slices().matching("..runner.cycle.(*)..")
                .should().beFreeOfCycles();

        assertThatThrownBy(() -> rule.check(cyclicClasses))
                .isInstanceOf(AssertionError.class)
                .hasMessageContaining("Cycle detected");
    }

    @Test
    @DisplayName("Edge Case: Disconnected/isolated slice does not trigger cycle violation")
    void isolatedSliceDoesNotTriggerCycleViolation() {
        JavaClasses nonCyclicClasses = new ClassFileImporter()
                .importClasses(SliceA.class);

        ArchRule rule = slices().matching("..runner.cycle.(*)..")
                .should().beFreeOfCycles();

        // An isolated slice without reciprocal dependency is cycle-free
        rule.check(nonCyclicClasses);
    }
}
