package ar.edu.utn.frc.tup.p4.grading.domain.composition;

import java.util.Set;

/**
 * Pure claim rule for manifest versions: version 1 is always claimable, version 2 only when composition grading is
 * enabled and the agent declared it, version 3 only when per-component grading is enabled and the agent declared
 * it, anything else never. An agent that declares nothing is a version 1 agent, so it cannot claim a v2 or v3 job
 * and then fail to read it. {@code ClaimGradingJob} asks it before every claim; the flags
 * ({@code sandbox.composition.enabled}, {@code sandbox.composition.per-component.enabled}) default to off and are
 * independent of each other.
 */
public final class ManifestVersionGate {

    /** Legacy manifest version. */
    private static final int V1 = 1;
    /** Composition manifest version. */
    private static final int V2 = 2;
    /** Per-component composition manifest version. */
    private static final int V3 = 3;

    private ManifestVersionGate() {
        // Utility class
    }

    /**
     * @param manifestVersion the {@code schema_version} the job's manifest needs
     * @param agentVersions the versions the agent declared, null or empty when it declared none
     * @param compositionEnabled whether this deployment grades compositions (v2)
     * @param perComponentEnabled whether this deployment grades per-component compositions (v3)
     * @return whether the agent may claim the job, or why not
     */
    public static ClaimDecision decide(final int manifestVersion, final Set<Integer> agentVersions,
                                       final boolean compositionEnabled, final boolean perComponentEnabled) {
        if (manifestVersion == V1) {
            return ClaimDecision.CLAIM;
        }
        if (manifestVersion == V2) {
            if (!compositionEnabled) {
                return ClaimDecision.REFUSE_COMPOSITION_DISABLED;
            }
            return agentVersions != null && agentVersions.contains(V2)
                    ? ClaimDecision.CLAIM
                    : ClaimDecision.REFUSE_AGENT_UNSUPPORTED;
        }
        if (manifestVersion == V3) {
            if (!perComponentEnabled) {
                return ClaimDecision.REFUSE_PER_COMPONENT_DISABLED;
            }
            return agentVersions != null && agentVersions.contains(V3)
                    ? ClaimDecision.CLAIM
                    : ClaimDecision.REFUSE_AGENT_UNSUPPORTED;
        }
        return ClaimDecision.REFUSE_UNKNOWN_VERSION;
    }
}
