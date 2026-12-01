package ar.edu.utn.frc.tup.p4.grading.usecase;

import ar.edu.utn.frc.tup.p4.grading.domain.GradingJob;
import ar.edu.utn.frc.tup.p4.grading.domain.composition.ComponentRuntime;
import ar.edu.utn.frc.tup.p4.grading.domain.composition.CompositionPlan;
import ar.edu.utn.frc.tup.p4.grading.domain.composition.InvalidCompositionPlanException;
import ar.edu.utn.frc.tup.p4.grading.domain.composition.PlanViolation;
import ar.edu.utn.frc.tup.p4.grading.domain.composition.WebStack;
import ar.edu.utn.frc.tup.p4.grading.domain.config.GradingConfig;
import ar.edu.utn.frc.tup.p4.grading.domain.manifest.RunnerKind;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Decides whether a job is a web service job and how the runner executes it. The only input is the {@code stack_id}
 * a selected component declared in the composition; a job that declares none keeps the runner kind of its profile,
 * so nothing changes for it.
 *
 * <p>Only one evaluated service is supported: the single-container design runs one service per job and nothing has
 * proven two of them (or a service next to console components) inside the same limits, so those jobs are refused
 * with {@link PlanViolation#SERVICE_STACK_UNAVAILABLE}.</p>
 */
public final class ServiceStackPolicy {

    /** {@code technology_id} of the JVM stacks in {@code web-stacks-v1.json}. */
    private static final String TECHNOLOGY_JAVA = "java";

    /** {@code technology_id} of the .NET stacks in {@code web-stacks-v1.json}. */
    private static final String TECHNOLOGY_CSHARP = "csharp";

    /** {@code technology_id} of the JavaScript stacks and of a JavaScript component without a stack. */
    private static final String TECHNOLOGY_JAVASCRIPT = "javascript";

    /** {@code technology_id} of the TypeScript stacks; graded by the same Vitest runner as JavaScript. */
    private static final String TECHNOLOGY_TYPESCRIPT = "typescript";

    private ServiceStackPolicy() {
        // Utility class
    }

    /**
     * Applies the rules that need no profile kind: every declared stack of an evaluated component must be run by the
     * job's profile, and a service job evaluates exactly one component.
     *
     * @param plan the composition plan of the job, null for a v1 job
     * @param profileId the grading profile id of the job
     * @return the service stack of the job, empty when it has none
     * @throws InvalidCompositionPlanException when a stack does not match the profile or the services are unavailable
     */
    public static Optional<WebStack> check(final CompositionPlan plan, final String profileId) {
        if (plan == null) {
            return Optional.empty();
        }
        final List<String> selected = plan.selectedComponentIds();
        final List<WebStack> services = new ArrayList<>();
        for (final String component : selected) {
            final Optional<WebStack> stack = plan.stackOf(component).flatMap(WebStackCatalog.contract()::find);
            if (stack.isPresent()) {
                requireProfile(stack.get(), profileId);
                if (stack.get().isService()) {
                    services.add(stack.get());
                }
            }
        }
        if (services.isEmpty()) {
            return Optional.empty();
        }
        if (services.size() > 1 || selected.size() > 1) {
            throw new InvalidCompositionPlanException(PlanViolation.SERVICE_STACK_UNAVAILABLE);
        }
        return Optional.of(services.get(0));
    }

    /**
     * @param plan the composition plan of the job, null for a v1 job
     * @param profileId the grading profile id of the job
     * @param profileKind the runner kind the profile has on its own
     * @return {@code dotnet_web} or {@code java_web} for a service job, otherwise {@code profileKind}
     * @throws InvalidCompositionPlanException when the job cannot run as a service
     */
    public static RunnerKind runnerKind(final CompositionPlan plan, final String profileId,
                                        final RunnerKind profileKind) {
        final Optional<WebStack> service = check(plan, profileId);
        if (service.isEmpty()) {
            return profileKind;
        }
        final String technology = service.get().technologyId();
        if ("csharp".equals(technology) && profileKind == RunnerKind.DOTNET) {
            return RunnerKind.DOTNET_WEB;
        }
        if ("java".equals(technology) && profileKind == RunnerKind.JUNIT) {
            return RunnerKind.JAVA_WEB;
        }
        throw new InvalidCompositionPlanException(PlanViolation.SERVICE_STACK_UNAVAILABLE);
    }

    /**
     * Same as {@link #check(CompositionPlan, String)} for the profile the job was accepted with; a row that did not
     * load it uses the profile its grading.yml names.
     *
     * @param plan the composition plan of the job, null for a v1 job
     * @param job the job being processed
     * @param config the validated grading configuration of the job
     * @return the service stack of the job, empty when it has none
     * @throws InvalidCompositionPlanException when a stack does not match the profile or the services are unavailable
     */
    public static Optional<WebStack> check(final CompositionPlan plan, final GradingJob job,
                                           final GradingConfig config) {
        return check(plan, job.getProfileId() != null ? job.getProfileId() : config.getProfile());
    }

    private static void requireProfile(final WebStack stack, final String profileId) {
        if (!stack.gradingProfile().equals(profileId)) {
            throw new InvalidCompositionPlanException(PlanViolation.STACK_PROFILE_MISMATCH);
        }
    }

    /**
     * Decides the runtime of every selected component independently: each one runs under its own declared web stack
     * (if any) or under the job's own profile and kind (if it declares none). Unlike {@link #check(CompositionPlan, String)},
     * there is no single profile every stack must match and no limit of one service: each component can be its own kind,
     * including several services at once.
     *
     * @param plan the composition plan of the job
     * @param jobProfileId the job's own profile id, used by a component that declares no stack
     * @param jobProfileKind the job's own profile's runner kind, used by a component that declares no stack
     * @param maxGradedComponents the configured cap on selected components (sandbox.composition.max-graded-components)
     * @return the runtime of every selected component id, in selection order
     * @throws InvalidCompositionPlanException COMPONENT_LIMIT_EXCEEDED when there are more selected components than
     *         maxGradedComponents; STACK_UNKNOWN when a declared stack_id is not in the web stack catalog
     */
    public static Map<String, ComponentRuntime> perComponent(final CompositionPlan plan, final String jobProfileId,
                                                             final RunnerKind jobProfileKind,
                                                             final int maxGradedComponents) {
        final List<String> selected = plan.selectedComponentIds();
        if (selected.size() > maxGradedComponents) {
            throw new InvalidCompositionPlanException(PlanViolation.COMPONENT_LIMIT_EXCEEDED);
        }
        final Map<String, ComponentRuntime> result = new LinkedHashMap<>();
        for (final String componentId : selected) {
            result.put(componentId, runtimeOf(plan, componentId, jobProfileId, jobProfileKind));
        }
        return result;
    }

    // Extracted so the allocations below are not inside the loop above (PMD AvoidInstantiatingObjectsInLoops):
    // each one is still built once per component, which this policy genuinely needs.
    private static ComponentRuntime runtimeOf(final CompositionPlan plan, final String componentId,
                                              final String jobProfileId, final RunnerKind jobProfileKind) {
        final Optional<String> declaredStackId = plan.stackOf(componentId);
        if (declaredStackId.isEmpty()) {
            return new ComponentRuntime(jobProfileId, jobProfileKind);
        }
        final WebStack stack = WebStackCatalog.contract().find(declaredStackId.get())
                .orElseThrow(() -> new InvalidCompositionPlanException(PlanViolation.STACK_UNKNOWN));
        return new ComponentRuntime(stack.gradingProfile(), kindOf(stack));
    }

    private static RunnerKind kindOf(final WebStack stack) {
        final String technology = stack.technologyId();
        final boolean service = stack.isService();
        if (TECHNOLOGY_JAVA.equals(technology)) {
            return service ? RunnerKind.JAVA_WEB : RunnerKind.JUNIT;
        }
        if (TECHNOLOGY_CSHARP.equals(technology)) {
            return service ? RunnerKind.DOTNET_WEB : RunnerKind.DOTNET;
        }
        if (TECHNOLOGY_JAVASCRIPT.equals(technology) || TECHNOLOGY_TYPESCRIPT.equals(technology)) {
            return RunnerKind.VITEST;
        }
        throw new InvalidCompositionPlanException(PlanViolation.SERVICE_STACK_UNAVAILABLE);
    }
}
