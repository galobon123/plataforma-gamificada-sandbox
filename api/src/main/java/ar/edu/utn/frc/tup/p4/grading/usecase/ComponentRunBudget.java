package ar.edu.utn.frc.tup.p4.grading.usecase;

import ar.edu.utn.frc.tup.p4.grading.domain.composition.CompositionPlan;
import ar.edu.utn.frc.tup.p4.grading.domain.config.GradingLimits;
import ar.edu.utn.frc.tup.p4.grading.domain.manifest.GradingManifest;
import ar.edu.utn.frc.tup.p4.grading.domain.profile.ToolSnapshot;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * The {@code timeout_sec} each graded component of a per-component job runs under, and the run budget they add
 * up to. {@link BuildGradingManifest} builds the manifest limits with these same functions and the dispatch asks
 * for the budget before the manifest exists, so the two can never disagree about the {@code grading.yml}
 * override or its cap.
 */
final class ComponentRunBudget {

    private ComponentRunBudget() {
    }

    /**
     * @param yml the {@code limits} of the grading.yml, null when it declares none
     * @param profileDefaultSec the job profile's default timeout
     * @return the timeout of a component that runs under the job's own profile: the override, else the default
     */
    static int jobTimeoutSec(final GradingLimits yml, final int profileDefaultSec) {
        return yml != null && yml.timeoutSec() != null ? yml.timeoutSec() : profileDefaultSec;
    }

    /**
     * @param yml the {@code limits} of the grading.yml, null when it declares none
     * @param snapshot the frozen profile of a component with its own stack
     * @return the override, else the profile default, never above that profile's own maximum
     */
    static int ownTimeoutSec(final GradingLimits yml, final ToolSnapshot snapshot) {
        return Math.min(yml != null && yml.timeoutSec() != null ? yml.timeoutSec() : snapshot.timeoutSec(),
                snapshot.maxTimeoutSec());
    }

    /**
     * The budget {@link GradingManifest#runBudgetSeconds()} reports for the manifest of this plan.
     *
     * @param plan composition plan of the job
     * @param yml the {@code limits} of the grading.yml, null when it declares none
     * @param jobProfileDefaultSec the job profile's default timeout
     * @param componentSnapshots frozen profile of each component with its own stack; the others run under the
     *                           job's profile
     * @return seconds, or null when the plan grades no component
     */
    static Integer of(final CompositionPlan plan, final GradingLimits yml, final int jobProfileDefaultSec,
                      final Map<String, ToolSnapshot> componentSnapshots) {
        final List<Integer> timeouts = new ArrayList<>();
        for (final String componentId : plan.componentIds()) {
            if (!plan.isGraded(componentId)) {
                continue;
            }
            final ToolSnapshot own = componentSnapshots.get(componentId);
            timeouts.add(own == null ? jobTimeoutSec(yml, jobProfileDefaultSec) : ownTimeoutSec(yml, own));
        }
        return GradingManifest.runBudgetOf(timeouts);
    }
}
