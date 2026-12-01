package ar.edu.utn.frc.tup.p4.grading.usecase;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.p4.grading.domain.composition.ComponentRuntime;
import ar.edu.utn.frc.tup.p4.grading.domain.composition.CompositionPlan;
import ar.edu.utn.frc.tup.p4.grading.domain.composition.InvalidCompositionPlanException;
import ar.edu.utn.frc.tup.p4.grading.domain.composition.PlanViolation;
import ar.edu.utn.frc.tup.p4.grading.domain.manifest.RunnerKind;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The runner kind of a job is the profile's own unless a selected component explicitly declares a service stack of
 * the contract that the job's profile runs.
 */
class ServiceStackPolicyTest {

    private static final String DOTNET = "dotnet10-mstest";

    private static final String JAVA = "java21-junit";

    private static final String JAVA_SPRING = "java21-spring";

    private static final String VITEST = "node22-vitest";

    private static CompositionPlan plan(final Map<String, String> stacks, final String... selected) {
        final Map<String, String> suites = new LinkedHashMap<>();
        for (final String id : selected) {
            suites.put(id + "-suite", id);
        }
        return CompositionPlan.of(List.of("api", "web", "lib", "billing", "reports"), List.of(selected), suites, stacks);
    }

    @Test
    @DisplayName("a plan without stack ids keeps the kind of the profile")
    void noStackKeepsTheProfileKind() {
        final CompositionPlan plan = plan(Map.of(), "api");

        assertThat(ServiceStackPolicy.runnerKind(plan, DOTNET, RunnerKind.DOTNET)).isEqualTo(RunnerKind.DOTNET);
        assertThat(ServiceStackPolicy.runnerKind(plan, JAVA, RunnerKind.JUNIT)).isEqualTo(RunnerKind.JUNIT);
        assertThat(ServiceStackPolicy.runnerKind(null, DOTNET, RunnerKind.DOTNET)).isEqualTo(RunnerKind.DOTNET);
    }

    @Test
    @DisplayName("a console stack of the same profile keeps the profile kind")
    void consoleStackKeepsTheProfileKind() {
        final CompositionPlan plan = plan(Map.of("api", "csharp-console"), "api");

        assertThat(ServiceStackPolicy.runnerKind(plan, DOTNET, RunnerKind.DOTNET)).isEqualTo(RunnerKind.DOTNET);
    }

    @Test
    @DisplayName("a csharp service stack on the dotnet profile runs as dotnet_web")
    void csharpServiceIsDotnetWeb() {
        for (final String stack : new String[] {"aspnet-core", "aspnet-core-efcore-sqlite"}) {
            final CompositionPlan plan = plan(Map.of("api", stack), "api");

            assertThat(ServiceStackPolicy.runnerKind(plan, DOTNET, RunnerKind.DOTNET))
                    .isEqualTo(RunnerKind.DOTNET_WEB);
        }
    }

    @Test
    @DisplayName("a java service stack on the java profile runs as java_web")
    void javaServiceIsJavaWeb() {
        for (final String stack : new String[] {"spring-boot", "spring-boot-jpa-h2"}) {
            final CompositionPlan plan = plan(Map.of("api", stack), "api");

            assertThat(ServiceStackPolicy.runnerKind(plan, JAVA_SPRING, RunnerKind.JUNIT)).isEqualTo(RunnerKind.JAVA_WEB);
        }
    }

    @Test
    @DisplayName("a stack of another profile is refused, never run with the job's profile")
    void profileMismatchIsRefused() {
        assertViolation(plan(Map.of("api", "aspnet-core"), "api"), JAVA, RunnerKind.JUNIT,
                PlanViolation.STACK_PROFILE_MISMATCH);
        assertViolation(plan(Map.of("api", "java-console"), "api"), DOTNET, RunnerKind.DOTNET,
                PlanViolation.STACK_PROFILE_MISMATCH);
    }

    @Test
    @DisplayName("two service components are unavailable")
    void multiServiceIsUnavailable() {
        assertViolation(plan(Map.of("api", "aspnet-core", "web", "aspnet-core"), "api", "web"), DOTNET,
                RunnerKind.DOTNET, PlanViolation.SERVICE_STACK_UNAVAILABLE);
    }

    @Test
    @DisplayName("a service next to another evaluated component is unavailable")
    void serviceMixedWithAnotherSelectedComponentIsUnavailable() {
        assertViolation(plan(Map.of("api", "aspnet-core", "web", "csharp-console"), "api", "web"), DOTNET,
                RunnerKind.DOTNET, PlanViolation.SERVICE_STACK_UNAVAILABLE);
        assertViolation(plan(Map.of("api", "aspnet-core"), "api", "web"), DOTNET, RunnerKind.DOTNET,
                PlanViolation.SERVICE_STACK_UNAVAILABLE);
    }

    @Test
    @DisplayName("a support component stack does not count as evaluated")
    void supportComponentStackIsIgnored() {
        final CompositionPlan plan = plan(Map.of("api", "aspnet-core", "lib", "aspnet-core"), "api");

        assertThat(ServiceStackPolicy.runnerKind(plan, DOTNET, RunnerKind.DOTNET)).isEqualTo(RunnerKind.DOTNET_WEB);
    }

    @Test
    @DisplayName("a profile whose own kind cannot run the stack is unavailable")
    void profileKindMismatchIsUnavailable() {
        assertViolation(plan(Map.of("api", "aspnet-core"), "api"), DOTNET, RunnerKind.VITEST,
                PlanViolation.SERVICE_STACK_UNAVAILABLE);
        assertViolation(plan(Map.of("api", "spring-boot"), "api"), JAVA_SPRING, RunnerKind.DOTNET,
                PlanViolation.SERVICE_STACK_UNAVAILABLE);
    }

    @Test
    @DisplayName("check() applies the profile and multi service rules without needing the profile kind")
    void checkAppliesTheKindFreeRules() {
        ServiceStackPolicy.check(plan(Map.of("api", "aspnet-core"), "api"), DOTNET);

        assertThatThrownBy(() -> ServiceStackPolicy.check(plan(Map.of("api", "aspnet-core"), "api"), JAVA))
                .isInstanceOfSatisfying(InvalidCompositionPlanException.class,
                        ex -> assertThat(ex.violation()).isEqualTo(PlanViolation.STACK_PROFILE_MISMATCH));
    }

    @Test
    @DisplayName("a component without a declared stack keeps the job profile and kind")
    void perComponentWithoutStackUsesJobProfileAndKind() {
        final CompositionPlan plan = plan(Map.of(), "api");

        final Map<String, ComponentRuntime> runtimes = ServiceStackPolicy.perComponent(plan, JAVA, RunnerKind.JUNIT, 5);

        assertThat(runtimes).containsExactly(Map.entry("api", new ComponentRuntime(JAVA, RunnerKind.JUNIT)));
    }

    @Test
    @DisplayName("a java console component runs as junit under its stack profile")
    void perComponentJavaConsoleIsJunit() {
        final CompositionPlan plan = plan(Map.of("api", "java-console"), "api");

        final Map<String, ComponentRuntime> runtimes = ServiceStackPolicy.perComponent(plan, DOTNET, RunnerKind.DOTNET, 5);

        assertThat(runtimes).containsExactly(Map.entry("api", new ComponentRuntime("java21-junit", RunnerKind.JUNIT)));
    }

    @Test
    @DisplayName("a javascript or typescript console component runs under vitest with its own stack profile")
    void perComponentScriptConsoleIsVitest() {
        final CompositionPlan plan = plan(Map.of("api", "javascript-console", "lib", "typescript-console"),
                "api", "lib");

        final Map<String, ComponentRuntime> runtimes = ServiceStackPolicy.perComponent(plan, JAVA, RunnerKind.JUNIT, 5);

        assertThat(runtimes).containsExactly(
                Map.entry("api", new ComponentRuntime(VITEST, RunnerKind.VITEST)),
                Map.entry("lib", new ComponentRuntime(VITEST, RunnerKind.VITEST)));
    }

    @Test
    @DisplayName("a csharp console component runs as dotnet under its stack profile")
    void perComponentCsharpConsoleIsDotnet() {
        final CompositionPlan plan = plan(Map.of("api", "csharp-console"), "api");

        final Map<String, ComponentRuntime> runtimes = ServiceStackPolicy.perComponent(plan, JAVA, RunnerKind.JUNIT, 5);

        assertThat(runtimes).containsExactly(Map.entry("api", new ComponentRuntime("dotnet10-mstest", RunnerKind.DOTNET)));
    }

    @Test
    @DisplayName("a spring boot service component runs as java_web under its stack profile")
    void perComponentSpringBootIsJavaWeb() {
        final CompositionPlan plan = plan(Map.of("api", "spring-boot"), "api");

        final Map<String, ComponentRuntime> runtimes = ServiceStackPolicy.perComponent(plan, DOTNET, RunnerKind.DOTNET, 5);

        assertThat(runtimes).containsExactly(Map.entry("api", new ComponentRuntime("java21-spring", RunnerKind.JAVA_WEB)));
    }

    @Test
    @DisplayName("an aspnet core service component runs as dotnet_web under its stack profile")
    void perComponentAspNetCoreIsDotnetWeb() {
        final CompositionPlan plan = plan(Map.of("api", "aspnet-core"), "api");

        final Map<String, ComponentRuntime> runtimes = ServiceStackPolicy.perComponent(plan, JAVA, RunnerKind.JUNIT, 5);

        assertThat(runtimes).containsExactly(Map.entry("api", new ComponentRuntime("dotnet10-mstest", RunnerKind.DOTNET_WEB)));
    }

    @Test
    @DisplayName("two distinct service components coexist in the same composition")
    void perComponentAllowsMultipleServices() {
        final CompositionPlan plan = plan(Map.of("api", "spring-boot", "web", "aspnet-core"), "api", "web");

        final Map<String, ComponentRuntime> runtimes = ServiceStackPolicy.perComponent(plan, JAVA, RunnerKind.JUNIT, 5);

        assertThat(runtimes).containsExactly(
                Map.entry("api", new ComponentRuntime("java21-spring", RunnerKind.JAVA_WEB)),
                Map.entry("web", new ComponentRuntime("dotnet10-mstest", RunnerKind.DOTNET_WEB)));
    }

    @Test
    @DisplayName("exceeding max graded components throws COMPONENT_LIMIT_EXCEEDED before checking stacks")
    void perComponentExceedingLimitThrowsViolationBeforeCheckingStacks() {
        final CompositionPlan plan = plan(Map.of("api", "nonexistent-stack", "web", "another-nonexistent-stack"),
                "api", "web");

        assertThatThrownBy(() -> ServiceStackPolicy.perComponent(plan, JAVA, RunnerKind.JUNIT, 1))
                .isInstanceOfSatisfying(InvalidCompositionPlanException.class,
                        ex -> assertThat(ex.violation()).isEqualTo(PlanViolation.COMPONENT_LIMIT_EXCEEDED));
    }

    @Test
    @DisplayName("the returned map preserves the exact selection order")
    void perComponentPreservesSelectionOrder() {
        final CompositionPlan plan = plan(Map.of(
                "web", "spring-boot",
                "billing", "csharp-console",
                "api", "java-console"
        ), "web", "billing", "api");

        final Map<String, ComponentRuntime> runtimes = ServiceStackPolicy.perComponent(plan, JAVA, RunnerKind.JUNIT, 5);

        assertThat(runtimes.keySet()).containsExactly("web", "billing", "api");
    }

    @Test
    @DisplayName("a stack id not in the catalog throws STACK_UNKNOWN")
    void perComponentUnknownStackThrowsStackUnknown() {
        final CompositionPlan plan = plan(Map.of("api", "nonexistent-stack"), "api");

        assertThatThrownBy(() -> ServiceStackPolicy.perComponent(plan, JAVA, RunnerKind.JUNIT, 5))
                .isInstanceOfSatisfying(InvalidCompositionPlanException.class,
                        ex -> assertThat(ex.violation()).isEqualTo(PlanViolation.STACK_UNKNOWN));
    }

    @Test
    @DisplayName("a javascript or typescript frontend component runs as vitest under node22-vitest")
    void perComponentFrontendStackIsVitest() {
        for (final String stack : new String[] {"javascript-frontend", "typescript-frontend"}) {
            final CompositionPlan plan = plan(Map.of("web", stack), "web");

            final Map<String, ComponentRuntime> runtimes = ServiceStackPolicy.perComponent(plan, JAVA, RunnerKind.JUNIT,
                    5);

            assertThat(runtimes).as(stack)
                    .containsExactly(Map.entry("web", new ComponentRuntime(VITEST, RunnerKind.VITEST)));
        }
    }

    @Test
    @DisplayName("a java service backend and a typescript frontend are graded each by its own runner")
    void perComponentJavaServiceNextToFrontend() {
        final CompositionPlan plan = plan(Map.of("api", "spring-boot", "web", "typescript-frontend"), "api", "web");

        final Map<String, ComponentRuntime> runtimes = ServiceStackPolicy.perComponent(plan, JAVA, RunnerKind.JUNIT, 5);

        assertThat(runtimes).containsExactly(
                Map.entry("api", new ComponentRuntime(JAVA_SPRING, RunnerKind.JAVA_WEB)),
                Map.entry("web", new ComponentRuntime(VITEST, RunnerKind.VITEST)));
    }

    @Test
    @DisplayName("a javascript component without a stack on a node22-vitest job keeps the vitest job kind")
    void perComponentJavascriptWithoutStackOnVitestJob() {
        final CompositionPlan plan = plan(Map.of(), "api");

        final Map<String, ComponentRuntime> runtimes = ServiceStackPolicy.perComponent(plan, VITEST,
                RunnerKind.VITEST, 5);

        assertThat(runtimes).containsExactly(Map.entry("api", new ComponentRuntime(VITEST, RunnerKind.VITEST)));
    }

    @Test
    @DisplayName("a frontend stack is never a service: v2 accepts it only on its own profile")
    void frontendStackIsNotAService() {
        final CompositionPlan plan = plan(Map.of("web", "javascript-frontend"), "web");

        assertThat(ServiceStackPolicy.check(plan, VITEST)).isEmpty();
        assertThat(ServiceStackPolicy.runnerKind(plan, VITEST, RunnerKind.VITEST)).isEqualTo(RunnerKind.VITEST);
        assertViolation(plan, JAVA, RunnerKind.JUNIT, PlanViolation.STACK_PROFILE_MISMATCH);
    }

    @Test
    @DisplayName("v2 refuses a java service next to a frontend: mixed profiles are v3 only")
    void v2RefusesServiceNextToFrontend() {
        assertViolation(plan(Map.of("api", "spring-boot", "web", "javascript-frontend"), "api", "web"), JAVA_SPRING,
                RunnerKind.JUNIT, PlanViolation.STACK_PROFILE_MISMATCH);
    }

    private static void assertViolation(final CompositionPlan plan, final String profileId, final RunnerKind kind,
                                        final PlanViolation expected) {
        assertThatThrownBy(() -> ServiceStackPolicy.runnerKind(plan, profileId, kind))
                .isInstanceOfSatisfying(InvalidCompositionPlanException.class,
                        ex -> assertThat(ex.violation()).isEqualTo(expected));
    }
}
