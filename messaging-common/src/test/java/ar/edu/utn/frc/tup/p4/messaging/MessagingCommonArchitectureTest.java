package ar.edu.utn.frc.tup.p4.messaging;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.lang.ArchRule;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Architecture tests enforcing the purity of the messaging-common contract module.
 *
 * <p>Contracts published to Kafka must remain free of heavyweight frameworks (Spring, JPA,
 * Hibernate, Servlets) and runner/api internal components. Production classes can only
 * depend on standard Java types, Jackson annotations, and classes within this library.</p>
 */
class MessagingCommonArchitectureTest {

    private static final String ROOT_PACKAGE = "ar.edu.utn.frc.tup.p4.messaging";
    private static final int EXPECTED_MINIMUM_CLASSES = 6;

    /**
     * Predicate defining approved dependencies for messaging contracts:
     * - Java language primitives and array types
     * - Standard Java platform classes (java.*, javax.* if applicable)
     * - Jackson annotations (com.fasterxml.jackson.annotation.*)
     * - Contract classes within this module (ar.edu.utn.frc.tup.p4.messaging.*)
     */
    static final DescribedPredicate<JavaClass> ALLOWED_CONTRACT_DEPENDENCIES =
            new DescribedPredicate<>("allowed contract dependencies: java.*, Jackson annotations, or messaging-common") {
                @Override
                public boolean test(JavaClass javaClass) {
                    if (javaClass.isPrimitive()) {
                        return true;
                    }
                    if (javaClass.isArray()) {
                        return test(javaClass.getBaseComponentType());
                    }
                    String packageName = javaClass.getPackageName();
                    return packageName.startsWith("java.")
                            || packageName.startsWith("com.fasterxml.jackson.annotation")
                            || packageName.startsWith(ROOT_PACKAGE);
                }
            };

    private static JavaClasses productionClasses;

    @BeforeAll
    static void setUp() {
        productionClasses = new ClassFileImporter()
                .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
                .importPackages(ROOT_PACKAGE);
    }

    @Test
    @DisplayName("Smoke: Production classes under messaging-common are imported and non-empty")
    void productionClassesMustBeImportedAndNonEmpty() {
        assertThat(productionClasses)
                .as("Messaging-common production classes must be discovered")
                .isNotEmpty();
        assertThat(productionClasses.size())
                .as("Expected at least the canonical contract classes in messaging-common")
                .isGreaterThanOrEqualTo(EXPECTED_MINIMUM_CLASSES);
    }

    @Test
    @DisplayName("R1: Production classes must only depend on java.*, Jackson annotations, and messaging-common")
    void productionClassesMustOnlyDependOnJavaAndJacksonAnnotations() {
        ArchRule rule = classes().that().resideInAPackage(ROOT_PACKAGE + "..")
                .should().onlyDependOnClassesThat(ALLOWED_CONTRACT_DEPENDENCIES)
                .as("Classes in messaging-common must only depend on java.*, Jackson annotations, and messaging-common");

        rule.check(productionClasses);
    }

    @Test
    @DisplayName("R2: Production classes must not depend on Spring, JPA, Servlets, or internal modules")
    void productionClassesMustNotDependOnFrameworksOrInternalModules() {
        ArchRule rule = noClasses().that().resideInAPackage(ROOT_PACKAGE + "..")
                .should().dependOnClassesThat().resideInAnyPackage(
                        "org.springframework..",
                        "jakarta.persistence..",
                        "jakarta.servlet..",
                        "com.fasterxml.jackson.databind..",
                        "ar.edu.utn.frc.tup.p4.api..",
                        "ar.edu.utn.frc.tup.p4.runner..",
                        "ar.edu.utn.frc.tup.p4.executions..",
                        "ar.edu.utn.frc.tup.p4.grading.."
                )
                .as("Classes in messaging-common must not depend on Spring, JPA, Servlets, or other internal modules");

        rule.check(productionClasses);
    }

    @Test
    @DisplayName("Edge Case: Predicate accurately distinguishes allowed vs forbidden dependencies")
    void allowedDependenciesPredicateValidatesTypesAccurately() {
        JavaClasses sampleClasses = new ClassFileImporter().importClasses(
                SampleTypesFixture.class,
                ObjectMapper.class
        );

        JavaClass fixture = sampleClasses.get(SampleTypesFixture.class);
        JavaClass stringClass = fixture.getField("text").getRawType();
        JavaClass byteArrayClass = fixture.getField("bytes").getRawType();
        JavaClass intClass = fixture.getField("number").getRawType();
        JavaClass objectMapperClass = sampleClasses.get(ObjectMapper.class);

        assertThat(ALLOWED_CONTRACT_DEPENDENCIES.test(stringClass)).isTrue();
        assertThat(ALLOWED_CONTRACT_DEPENDENCIES.test(intClass)).isTrue();
        assertThat(ALLOWED_CONTRACT_DEPENDENCIES.test(byteArrayClass)).isTrue();
        assertThat(ALLOWED_CONTRACT_DEPENDENCIES.test(objectMapperClass))
                .as("ObjectMapper is from jackson-databind and must NOT be an allowed compile dependency")
                .isFalse();
    }

    /**
     * Test fixture declaring sample allowed types to test the predicate on primitives, arrays, and standard types.
     */
    private static final class SampleTypesFixture {
        @SuppressWarnings("unused")
        private String text;
        @SuppressWarnings("unused")
        private byte[] bytes;
        @SuppressWarnings("unused")
        private int number;
    }

    @Test
    @DisplayName("Mutation / Error Case: ArchRule fails when an unauthorized dependency is introduced")
    void archRuleFailsWhenUnauthorizedDependencyIsIntroduced() {
        // Sample fixture class violating the purity rule by holding a reference to ObjectMapper (jackson-databind)
        JavaClasses violatingClasses = new ClassFileImporter().importClasses(ViolatingContractFixture.class);

        ArchRule rule = classes().should().onlyDependOnClassesThat(ALLOWED_CONTRACT_DEPENDENCIES);

        assertThatThrownBy(() -> rule.check(violatingClasses))
                .isInstanceOf(AssertionError.class)
                .hasMessageContaining("ObjectMapper");
    }

    /**
     * Test fixture intentionally referencing ObjectMapper to simulate an architectural violation.
     */
    private static final class ViolatingContractFixture {
        @SuppressWarnings("unused")
        private ObjectMapper forbiddenMapper;
    }
}
