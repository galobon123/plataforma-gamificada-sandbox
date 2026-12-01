package ar.edu.utn.frc.tup.p4.agent;

import ar.edu.utn.frc.tup.p4.agent.cycle.slicea.SliceA;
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
 * Architecture tests enforcing cycle-free subpackages and proper layering in grader-agent.
 *
 * <p>The agent splits into subpackages (credentials, manifest, runner container, result
 * normalization, publication). Slices defined by these subpackages must form a directed
 * acyclic graph, and the JUnit Platform launcher must stay out of the agent.</p>
 */
class GraderAgentArchitectureTest {

    private static final String ROOT = "ar.edu.utn.frc.tup.p4.agent";
    private static final int EXPECTED_MINIMUM_CLASSES = 40;

    private static JavaClasses productionClasses;

    @BeforeAll
    static void setUp() {
        productionClasses = new ClassFileImporter()
                .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
                .importPackages(ROOT);
    }

    @Test
    @DisplayName("Smoke: Production classes under grader-agent are imported and non-empty")
    void graderAgentProductionClassesMustBeImportedAndNonEmpty() {
        assertThat(productionClasses)
                .as("Grader-agent production classes must be discovered")
                .isNotEmpty();
        assertThat(productionClasses.size())
                .as("Expected at least the canonical core classes in grader-agent")
                .isGreaterThanOrEqualTo(EXPECTED_MINIMUM_CLASSES);
    }

    @Test
    @DisplayName("R1: Subpackages of grader-agent must be free of cycles")
    void graderAgentSubpackagesMustBeFreeOfCycles() {
        slices().matching(ROOT + ".(*)..")
                .should().beFreeOfCycles()
                .as("Subpackages under grader-agent must not have cyclic dependencies")
                .check(productionClasses);
    }

    @Test
    @DisplayName("R2: The JUnit Platform launcher must not be used by the agent (issue #561)")
    void graderAgentMustNotDependOnTheJunitPlatformLauncher() {
        noClasses().that().resideInAPackage(ROOT + "..")
                .should().dependOnClassesThat().resideInAPackage("org.junit.platform.launcher..")
                .as("The launcher lives in /libs of the runner image, never in the grader-agent classpath")
                .check(productionClasses);
    }

    @Test
    @DisplayName("Mutation / Error Case: ArchUnit detects and fails on cyclic dependencies")
    void archRuleFailsWhenPackageCycleIsDetected() {
        JavaClasses cyclicClasses = new ClassFileImporter()
                .importPackages(ROOT + ".cycle..");

        ArchRule rule = slices().matching("..agent.cycle.(*)..")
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

        ArchRule rule = slices().matching("..agent.cycle.(*)..")
                .should().beFreeOfCycles();

        // An isolated slice without reciprocal dependency is cycle-free
        rule.check(nonCyclicClasses);
    }
}
