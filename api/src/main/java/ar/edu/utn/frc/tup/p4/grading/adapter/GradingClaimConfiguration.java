package ar.edu.utn.frc.tup.p4.grading.adapter;

import ar.edu.utn.frc.tup.p4.grading.domain.port.GradingJobClaims;
import ar.edu.utn.frc.tup.p4.grading.usecase.BuildGradingManifest;
import ar.edu.utn.frc.tup.p4.grading.usecase.ClaimGradingJob;
import ar.edu.utn.frc.tup.p4.shared.security.JobTokenUsage;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;

/**
 * Wires the claim use case (HU-3.1-T2). Kept apart from
 * {@link GradingManifestConfiguration} so the manifest wiring does not depend
 * on the claim collaborators.
 */
@Configuration
public class GradingClaimConfiguration {

    /**
     * @param build builds the manifest of a job
     * @param claims claims jobs for agent runs
     * @param clock the shared clock
     * @param tokenUsage optional atomic consumer for per-job tokens
     * @param compositionEnabled whether this deployment grades composition manifests (v2); off by default
     * @param perComponentEnabled whether this deployment grades per-component manifests (v3); off by default
     * @return the use case that serves the manifest and claims the job
     */
    @Bean
    public ClaimGradingJob claimGradingJob(final BuildGradingManifest build, final GradingJobClaims claims,
                                           final Clock clock, final ObjectProvider<JobTokenUsage> tokenUsage,
                                           @Value("${sandbox.composition.enabled:false}")
                                           final boolean compositionEnabled,
                                           @Value("${sandbox.composition.per-component.enabled:false}")
                                           final boolean perComponentEnabled) {
        return new ClaimGradingJob(build, claims, clock, tokenUsage.getIfAvailable(), compositionEnabled,
                perComponentEnabled);
    }
}
