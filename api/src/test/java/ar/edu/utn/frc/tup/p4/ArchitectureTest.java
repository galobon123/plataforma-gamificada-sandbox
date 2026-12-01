package ar.edu.utn.frc.tup.p4;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.transaction.annotation.Transactional;

import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideInAnyPackage;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideOutsideOfPackage;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.methods;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices;

/**
 * Architecture tests enforcing domain modularity and hexagonal boundaries.
 * Every rule is live: none is frozen, so a new violation fails the build.
 */
class ArchitectureTest {

    private static final String ROOT = "ar.edu.utn.frc.tup.p4";
    private static final String EXECUTIONS = ROOT + ".executions..";
    private static final String GRADING = ROOT + ".grading..";
    private static final String SECURITY = ROOT + ".security..";
    private static final String OBSERVABILITY = ROOT + ".observability..";
    private static final String SHARED = ROOT + ".shared..";
    /** Platform event contracts of the messaging-common library. */
    private static final String MESSAGING = ROOT + ".messaging..";
    /** Gateway identity-header classes: exactly the security package, no subpackage. */
    private static final String SECURITY_HEADERS = ROOT + ".security";
    /** Grader-agent OIDC authentication (issue #220). */
    private static final String SECURITY_AGENT = ROOT + ".security.agent..";

    private static JavaClasses classes;

    @BeforeAll
    static void setUp() {
        classes = new ClassFileImporter()
                .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
                .importPackages(ROOT);
    }

    @Test
    @DisplayName("R1: High-level packages must be free of cycles")
    void highLevelPackagesMustBeFreeOfCycles() {
        slices().matching(ROOT + ".(*)..")
                .should().beFreeOfCycles()
                .check(classes);
    }

    @Test
    @DisplayName("R2a: executions must not depend on grading")
    void executionsMustNotDependOnGrading() {
        noClasses().that().resideInAPackage(EXECUTIONS)
                .should().dependOnClassesThat().resideInAPackage(GRADING)
                .check(classes);
    }

    @Test
    @DisplayName("R2b: grading reaches executions only through its domain and ports")
    void gradingReachesExecutionsOnlyThroughItsDomain() {
        noClasses().that().resideInAPackage(GRADING)
                .should().dependOnClassesThat()
                .resideInAnyPackage(ROOT + ".executions.adapter..", ROOT + ".executions.usecase..")
                .check(classes);
    }

    @Test
    @DisplayName("R3: Domain and usecase must not depend on adapters or infrastructure")
    void domainAndUsecaseMustNotDependOnAdapters() {
        noClasses().that().resideInAnyPackage("..domain..", "..usecase..")
                .should().dependOnClassesThat()
                .resideInAnyPackage("..adapter..", "org.springframework..",
                        "jakarta.persistence..", "com.fasterxml.jackson.annotation..")
                .check(classes);
    }

    @Test
    @DisplayName("R4: Controller must not depend on persistence directly")
    void controllersMustNotDependOnPersistence() {
        noClasses().that().resideInAPackage("..adapter.controller..")
                .should().dependOnClassesThat()
                .resideInAPackage("..adapter.persistence..")
                .check(classes);
    }

    @Test
    @DisplayName("R5a: Shared depends on no other package of the project")
    void sharedMustNotDependOnOtherProjectPackages() {
        classes().that().resideInAPackage(SHARED)
                .should().onlyDependOnClassesThat(resideOutsideOfPackage(ROOT + "..")
                        .or(resideInAnyPackage(SHARED, MESSAGING)))
                .check(classes);
    }

    @Test
    @DisplayName("R5b: Security and observability depend on no business module")
    void securityAndObservabilityDependOnNoBusinessModule() {
        noClasses().that().resideInAnyPackage(SECURITY, OBSERVABILITY)
                .should().dependOnClassesThat().resideInAnyPackage(EXECUTIONS, GRADING)
                .check(classes);
        noClasses().that().resideInAPackage(SECURITY)
                .should().dependOnClassesThat().resideInAPackage(OBSERVABILITY)
                .check(classes);
        noClasses().that().resideInAPackage(OBSERVABILITY)
                .should().dependOnClassesThat().resideInAPackage(SECURITY)
                .check(classes);
    }

    @Test
    @DisplayName("R6: Agent OIDC authentication and gateway identity-header classes do not depend on each other")
    void agentAuthenticationAndIdentityHeadersDoNotDependOnEachOther() {
        noClasses().that().resideInAPackage(SECURITY_AGENT)
                .should().dependOnClassesThat().resideInAPackage(SECURITY_HEADERS)
                .check(classes);
        noClasses().that().resideInAPackage(SECURITY_HEADERS)
                .should().dependOnClassesThat().resideInAPackage(SECURITY_AGENT)
                .check(classes);
    }

    @Test
    @DisplayName("R7: Core domain models must not depend on use case layer")
    void domainMustNotDependOnUseCases() {
        noClasses().that().resideInAPackage("..domain..")
                .should().dependOnClassesThat().resideInAPackage("..usecase..")
                .check(classes);
    }

    @Test
    @DisplayName("R8: Ports declared under domain.port must be interfaces")
    void portsMustBeInterfaces() {
        classes().that().resideInAPackage("..domain.port..")
                .and().areNotAssignableTo(Throwable.class)
                .should().beInterfaces()
                .check(classes);
    }

    @Test
    @DisplayName("R9: Domain and use case layers must not depend on servlet abstractions")
    void domainAndUseCasesMustNotDependOnServlet() {
        noClasses().that().resideInAnyPackage("..domain..", "..usecase..")
                .should().dependOnClassesThat().resideInAPackage("jakarta.servlet..")
                .check(classes);
    }

    @Test
    @DisplayName("R10: Modifying queries in repositories must be annotated with @Transactional")
    void modifyingQueriesInRepositoriesMustBeTransactional() {
        methods().that().areAnnotatedWith(Modifying.class)
                .should().beAnnotatedWith(Transactional.class)
                .as("Every @Modifying repository method must declare @Transactional (#494)")
                .check(classes);
    }
}
