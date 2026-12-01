package ar.edu.utn.frc.tup.p4.grading.adapter.jenkins;

import ar.edu.utn.frc.tup.p4.grading.domain.GradingJob;
import ar.edu.utn.frc.tup.p4.grading.domain.port.CredentialResolver;
import ar.edu.utn.frc.tup.p4.grading.domain.JenkinsEndpoint;
import ar.edu.utn.frc.tup.p4.grading.domain.port.JenkinsEndpointResolver;
import ar.edu.utn.frc.tup.p4.grading.domain.port.PermanentDispatchException;
import ar.edu.utn.frc.tup.p4.grading.domain.port.PipelineTargets;
import ar.edu.utn.frc.tup.p4.grading.domain.target.CredentialUnavailableException;
import ar.edu.utn.frc.tup.p4.grading.domain.target.PipelineTarget;
import ar.edu.utn.frc.tup.p4.grading.domain.target.PipelineTargetKind;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

/**
 * Resolves the Jenkins from the registered {@code JENKINS} pipeline targets
 * (base_url, workflow = job, credential_ref = {@code <user>:<api-token>}). When
 * several are active the default one wins (otherwise the lowest id); the
 * fallback (the properties) is only the bootstrap when none is registered.
 * Jobs already dispatched keep their stored endpoint (HU-10.2-T2).
 */
public final class PipelineTargetJenkinsEndpointResolver implements JenkinsEndpointResolver {

    /** Registered destinations. */
    private final PipelineTargets targets;
    /** Resolves credential references. */
    private final CredentialResolver credentials;
    /** Bootstrap used when no destination is registered, may be null. */
    private final JenkinsEndpointResolver fallback;

    /**
     * @param pipelineTargets registered destinations
     * @param credentialResolver resolves credential references
     * @param bootstrap used when no destination is registered, may be null
     */
    public PipelineTargetJenkinsEndpointResolver(final PipelineTargets pipelineTargets,
                                                 final CredentialResolver credentialResolver,
                                                 final JenkinsEndpointResolver bootstrap) {
        this.targets = pipelineTargets;
        this.credentials = credentialResolver;
        this.fallback = bootstrap;
    }

    @Override
    public JenkinsEndpoint resolve(final GradingJob job) {
        final List<PipelineTarget> active = targets.findAll().stream()
                .filter(t -> t.kind() == PipelineTargetKind.JENKINS && t.active())
                .sorted(Comparator.comparing((PipelineTarget t) -> !t.defaultTarget())
                        .thenComparing(PipelineTarget::id, Comparator.nullsLast(Long::compare)))
                .toList();
        if (active.isEmpty()) {
            if (fallback == null) {
                throw new PermanentDispatchException("There is no active JENKINS pipeline target");
            }
            return fallback.resolve(job);
        }
        return endpointOf(active.get(0), active.get(0).workflow());
    }

    @Override
    public JenkinsEndpoint resolveTarget(final PipelineTarget target) {
        if (target == null) {
            return resolve(null);
        }
        return endpointOf(target, target.workflow());
    }

    @Override
    public JenkinsEndpoint resolveStored(final String baseUrl, final String jobName) {
        final Optional<PipelineTarget> known = targets.findAll().stream()
                .filter(t -> t.kind() == PipelineTargetKind.JENKINS && normalized(t.baseUrl()).equals(baseUrl))
                .findFirst();
        if (known.isPresent()) {
            return endpointOf(known.get(), jobName);
        }
        if (fallback == null) {
            throw new PermanentDispatchException("No JENKINS pipeline target is registered for the stored URL");
        }
        return fallback.resolveStored(baseUrl, jobName);
    }

    private JenkinsEndpoint endpointOf(final PipelineTarget target, final String jobName) {
        final String secret;
        try {
            secret = credentials.resolve(target.credentialRef());
        } catch (CredentialUnavailableException e) {
            throw new PermanentDispatchException(e.getMessage(), e);
        }
        final int colon = secret.indexOf(':');
        if (colon < 1 || colon == secret.length() - 1) {
            throw new PermanentDispatchException(
                    "The Jenkins credential " + target.credentialRef() + " must be <user>:<api-token>");
        }
        return new JenkinsEndpoint(normalized(target.baseUrl()), jobName, secret.substring(0, colon),
                secret.substring(colon + 1));
    }

    private static String normalized(final String baseUrl) {
        return baseUrl == null ? "" : baseUrl.replaceAll("/+$", "");
    }
}
