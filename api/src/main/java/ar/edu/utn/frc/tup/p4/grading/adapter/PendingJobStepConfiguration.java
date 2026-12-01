package ar.edu.utn.frc.tup.p4.grading.adapter;

import ar.edu.utn.frc.tup.p4.grading.adapter.github.GitHubProperties;
import ar.edu.utn.frc.tup.p4.grading.domain.config.GradingConfigParser;
import ar.edu.utn.frc.tup.p4.grading.domain.port.DispatchMetrics;
import ar.edu.utn.frc.tup.p4.grading.domain.port.DownloadFailures;
import ar.edu.utn.frc.tup.p4.grading.domain.port.GitHubContentsClient;
import ar.edu.utn.frc.tup.p4.grading.domain.port.GradingJobWriter;
import ar.edu.utn.frc.tup.p4.grading.domain.port.GradingProfileCatalog;
import ar.edu.utn.frc.tup.p4.grading.usecase.JobOutcomePorts;
import ar.edu.utn.frc.tup.p4.grading.usecase.JobRetryPolicies;
import ar.edu.utn.frc.tup.p4.grading.usecase.PendingJobStep;
import ar.edu.utn.frc.tup.p4.grading.usecase.PipelineRouter;
import ar.edu.utn.frc.tup.p4.grading.usecase.PipelineTargetResolver;
import ar.edu.utn.frc.tup.p4.grading.usecase.RetryConfig;
import ar.edu.utn.frc.tup.p4.grading.usecase.RetryPolicy;
import ar.edu.utn.frc.tup.p4.grading.usecase.TarballDownloader;
import java.time.Clock;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Wires the PENDING step, only when the coordinator is on (HU-2.3-T3). */
@Configuration
@ConditionalOnProperty(name = "app.grading.coordinator.enabled", havingValue = "true")
@EnableConfigurationProperties({DispatchRetryProperties.class, NoTargetProperties.class})
public class PendingJobStepConfiguration {

    /**
     * @param properties the GitHub settings holding the backoff
     * @return the policy that caps the download attempts of a job
     */
    @Bean
    public RetryPolicy retryPolicy(final GitHubProperties properties) {
        return backoff(properties, properties.maxDownloadAttempts());
    }

    /**
     * @param writer the write port
     * @param downloadFailures counts the download failures (issue #461)
     * @param dispatchMetrics records metrics for dispatches (issue #558)
     * @return the ports that receive the outcome of a PENDING job
     */
    @Bean
    public JobOutcomePorts jobOutcomePorts(final GradingJobWriter writer,
                                           final DownloadFailures downloadFailures,
                                           final DispatchMetrics dispatchMetrics) {
        return new JobOutcomePorts(writer, downloadFailures, dispatchMetrics);
    }

    /**
     * @param github the GitHub settings holding the download backoff
     * @param dispatchRetry the cap and backoff of the dispatch attempts (issues #422, #438)
     * @param noTarget the parking and the maximum age of a job with no target (#545)
     * @return the three policies of a PENDING job
     */
    @Bean
    public JobRetryPolicies jobRetryPolicies(final GitHubProperties github,
                                             final DispatchRetryProperties dispatchRetry,
                                             final NoTargetProperties noTarget) {
        // The download policy is no bean of its own here: a second RetryPolicy bean would be ambiguous.
        return new JobRetryPolicies(retryPolicy(github), dispatchPolicy(dispatchRetry), noTarget.toPolicy());
    }

    /**
     * @param contentsClient the GitHub contents client
     * @param parser the grading.yml parser
     * @param router registry routing dispatch by destination (HU-10.2-T2)
     * @param outcomes the write port, download failure count, and dispatch metrics
     * @param targetResolver resolves the job's destination
     * @param policies the download, dispatch and no-target policies
     * @param compositionEnabled whether this deployment grades composition manifests (v2); off by default
     * @param perComponentEnabled whether this deployment grades per-component manifests (v3); off by default
     * @param maxGradedComponents cap on selected components of a per-component job
     * @param profiles the live grading profile catalog, to freeze a component's own stack at dispatch
     * @return the step the coordinator runs for each claimed job
     */
    @Bean
    public PendingJobStep pendingJobStep(final GitHubContentsClient contentsClient,
                                         final GradingConfigParser parser,
                                         final PipelineRouter router,
                                         final JobOutcomePorts outcomes,
                                         final PipelineTargetResolver targetResolver,
                                         final JobRetryPolicies policies,
                                         @Value("${sandbox.composition.enabled:false}")
                                         final boolean compositionEnabled,
                                         @Value("${sandbox.composition.per-component.enabled:false}")
                                         final boolean perComponentEnabled,
                                         @Value("${sandbox.composition.max-graded-components:4}")
                                         final int maxGradedComponents,
                                         final GradingProfileCatalog profiles) {
        return new PendingJobStep(new TarballDownloader(contentsClient), parser, router,
                targetResolver, outcomes, policies, Clock.systemUTC())
                .withCompositionGrading(compositionEnabled)
                .withPerComponentGrading(perComponentEnabled, maxGradedComponents, profiles);
    }

    /**
     * @param properties the dispatch settings (cap and own backoff, issue #438)
     * @return the policy that caps and paces the dispatch attempts of a job
     */
    static RetryPolicy dispatchPolicy(final DispatchRetryProperties properties) {
        return new RetryPolicy(new RetryConfig(properties.maxAttempts(),
                Duration.ofMillis(properties.backoffInitialMs()), Duration.ofMillis(properties.backoffMaxMs()),
                properties.backoffMultiplier()));
    }

    private static RetryPolicy backoff(final GitHubProperties properties, final int maxAttempts) {
        return new RetryPolicy(new RetryConfig(maxAttempts,
                Duration.ofMillis(properties.backoffInitialMs()), Duration.ofMillis(properties.backoffMaxMs()),
                properties.backoffMultiplier()));
    }
}
