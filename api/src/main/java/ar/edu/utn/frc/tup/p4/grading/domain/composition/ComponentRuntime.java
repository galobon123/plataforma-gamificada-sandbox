package ar.edu.utn.frc.tup.p4.grading.domain.composition;

import ar.edu.utn.frc.tup.p4.grading.domain.manifest.RunnerKind;

/**
 * The runtime a single graded component runs under in a per-component job (#725): its grading profile and runner
 * kind, decided independently of every other component. Unlike the single-service job of {@link
 * ServiceStackPolicy#check(CompositionPlan, String)}, there is no job-wide profile every stack must match: each
 * component's own stack (or the job's own profile, for a component that declares none) decides its own runtime.
 *
 * @param profileId grading profile id this component runs under
 * @param kind runner kind this component runs under
 */
public record ComponentRuntime(String profileId, RunnerKind kind) {
}
