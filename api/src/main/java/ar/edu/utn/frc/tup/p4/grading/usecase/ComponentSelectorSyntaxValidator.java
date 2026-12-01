package ar.edu.utn.frc.tup.p4.grading.usecase;

import ar.edu.utn.frc.tup.p4.grading.domain.GradingJob;
import ar.edu.utn.frc.tup.p4.grading.domain.composition.CompositionPlan;
import ar.edu.utn.frc.tup.p4.grading.domain.composition.WebStack;
import ar.edu.utn.frc.tup.p4.grading.domain.config.GradingConfig;
import ar.edu.utn.frc.tup.p4.grading.domain.config.GradingSuite;
import ar.edu.utn.frc.tup.p4.grading.domain.config.SelectorSyntax;
import ar.edu.utn.frc.tup.p4.grading.domain.port.GradingProfileCatalog;
import ar.edu.utn.frc.tup.p4.grading.domain.profile.TestRuntime;
import ar.edu.utn.frc.tup.p4.grading.domain.profile.ToolSnapshot;
import java.util.Map;
import java.util.Optional;

/**
 * Validates the selector syntax of every suite against the runtime of the component it evaluates (#725).
 *
 * <p>During structural parsing, suites that belong to a composition are validated with {@link SelectorSyntax#ANY}
 * because the per-component stacks are not yet known. At dispatch time, once the composition plan and stacks are
 * available, this validator strictly validates each suite against the real syntax of its component.</p>
 */
final class ComponentSelectorSyntaxValidator {

    private ComponentSelectorSyntaxValidator() {
        // Utility class
    }

    /**
     * Strictly validates the selector syntax of every suite mapped to a component.
     *
     * @param config the parsed grading configuration
     * @param plan the validated composition plan
     * @param job the claimed grading job
     * @param frozenTool the job's frozen tool snapshot; may be null
     * @param componentSnapshots frozen tool snapshots by component id; empty when not per-component
     * @param profiles the live grading profile catalog; may be null
     * @throws ar.edu.utn.frc.tup.p4.grading.domain.config.InvalidGradingConfigurationException
     *         when a suite's selector syntax does not match its component's runtime syntax
     */
    static void validate(final GradingConfig config,
                         final CompositionPlan plan,
                         final GradingJob job,
                         final ToolSnapshot frozenTool,
                         final Map<String, ToolSnapshot> componentSnapshots,
                         final GradingProfileCatalog profiles) {
        if (config == null || plan == null || config.getSuiteToComponent().isEmpty()) {
            return;
        }
        for (final GradingSuite suite : config.getSuites()) {
            final String componentId = config.getSuiteToComponent().get(suite.getId());
            if (componentId == null) {
                continue;
            }
            final SelectorSyntax syntax = resolveSyntax(componentId, plan, job, frozenTool,
                    componentSnapshots, profiles);
            if (suite.getSelect() != null) {
                suite.getSelect().validate(suite.getId(), suite.getName(), syntax);
            }
        }
    }

    /**
     * Validates the selector syntax of every composition suite against the job's single profile syntax (#725).
     *
     * <p>When a composition job falls back to a v2 single-runner manifest, all suites are executed by the single runner
     * of the job and must adhere to its test framework selector syntax.</p>
     *
     * @param config the parsed grading configuration
     * @param job the claimed grading job
     * @param frozenTool the job's frozen tool snapshot; may be null
     * @param profiles the live grading profile catalog; may be null
     * @throws ar.edu.utn.frc.tup.p4.grading.domain.config.InvalidGradingConfigurationException
     *         when any suite's selector syntax does not match the job's profile syntax
     */
    static void validateForJobProfile(final GradingConfig config,
                                      final GradingJob job,
                                      final ToolSnapshot frozenTool,
                                      final GradingProfileCatalog profiles) {
        if (config == null || config.getSuiteToComponent().isEmpty()) {
            return;
        }
        final SelectorSyntax syntax = fromJobProfile(job, frozenTool, profiles);
        for (final GradingSuite suite : config.getSuites()) {
            final String componentId = config.getSuiteToComponent().get(suite.getId());
            if (componentId == null) {
                continue;
            }
            if (suite.getSelect() != null) {
                suite.getSelect().validate(suite.getId(), suite.getName(), syntax);
            }
        }
    }

    static SelectorSyntax resolveSyntax(final String componentId,
                                        final CompositionPlan plan,
                                        final GradingJob job,
                                        final ToolSnapshot frozenTool,
                                        final Map<String, ToolSnapshot> componentSnapshots,
                                        final GradingProfileCatalog profiles) {
        final SelectorSyntax fromSnapshot = fromComponentSnapshot(componentId, componentSnapshots);
        if (fromSnapshot != null) {
            return fromSnapshot;
        }
        final SelectorSyntax fromStack = fromDeclaredStack(componentId, plan, job, frozenTool, profiles);
        if (fromStack != null) {
            return fromStack;
        }
        return fromJobProfile(job, frozenTool, profiles);
    }

    private static SelectorSyntax fromComponentSnapshot(final String componentId,
                                                        final Map<String, ToolSnapshot> componentSnapshots) {
        if (componentSnapshots == null || !componentSnapshots.containsKey(componentId)) {
            return null;
        }
        final ToolSnapshot snapshot = componentSnapshots.get(componentId);
        if (snapshot != null && snapshot.selectorSyntax() != null) {
            return TestRuntime.fromSnapshot(snapshot.selectorSyntax()).syntax();
        }
        return null;
    }

    private static SelectorSyntax fromDeclaredStack(final String componentId,
                                                    final CompositionPlan plan,
                                                    final GradingJob job,
                                                    final ToolSnapshot frozenTool,
                                                    final GradingProfileCatalog profiles) {
        if (plan == null) {
            return null;
        }
        final Optional<String> declaredStackId = plan.stackOf(componentId);
        if (declaredStackId.isEmpty()) {
            return null;
        }
        final Optional<WebStack> stack = WebStackCatalog.contract().find(declaredStackId.get());
        if (stack.isEmpty()) {
            return null;
        }
        final String profileId = stack.get().gradingProfile();
        if (frozenTool != null && job != null && profileId.equals(job.getProfileId())
                && frozenTool.selectorSyntax() != null) {
            return TestRuntime.fromSnapshot(frozenTool.selectorSyntax()).syntax();
        }
        if (profiles != null) {
            return profiles.find(profileId).map(SelectorSyntax::of).orElse(null);
        }
        return null;
    }

    static SelectorSyntax fromJobProfile(final GradingJob job,
                                         final ToolSnapshot frozenTool,
                                         final GradingProfileCatalog profiles) {
        if (frozenTool != null && frozenTool.selectorSyntax() != null) {
            return TestRuntime.fromSnapshot(frozenTool.selectorSyntax()).syntax();
        }
        if (profiles != null && job != null && job.getProfileId() != null) {
            return profiles.find(job.getProfileId()).map(SelectorSyntax::of).orElse(SelectorSyntax.JAVA);
        }
        return SelectorSyntax.JAVA;
    }
}
