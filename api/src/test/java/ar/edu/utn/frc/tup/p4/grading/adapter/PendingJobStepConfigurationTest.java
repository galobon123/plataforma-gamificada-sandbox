package ar.edu.utn.frc.tup.p4.grading.adapter;

import ar.edu.utn.frc.tup.p4.grading.adapter.github.GitHubProperties;
import ar.edu.utn.frc.tup.p4.grading.domain.target.PipelineTargetKind;
import ar.edu.utn.frc.tup.p4.grading.domain.config.GradingConfigParser;
import ar.edu.utn.frc.tup.p4.grading.domain.port.DownloadFailures;
import ar.edu.utn.frc.tup.p4.grading.domain.port.GitHubContentsClient;
import ar.edu.utn.frc.tup.p4.grading.domain.port.GradingJobWriter;
import ar.edu.utn.frc.tup.p4.grading.domain.port.GradingPipeline;
import ar.edu.utn.frc.tup.p4.grading.usecase.RetryOutcome;
import ar.edu.utn.frc.tup.p4.grading.usecase.RetryPolicy;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** The retry policy bean is built from the {@code app.github} backoff settings (HU-2.3-T3). */
class PendingJobStepConfigurationTest {

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(GitHubProperties.class)
    static class PropertiesConfig {

        @Bean
        GitHubContentsClient contentsClient() {
            return mock(GitHubContentsClient.class);
        }

        @Bean
        GradingConfigParser parser() {
            return ar.edu.utn.frc.tup.p4.grading.GradingProfileFixtures.parser();
        }

        @Bean
        GradingPipeline pipeline() {
            final GradingPipeline pipeline = mock(GradingPipeline.class);
            when(pipeline.kind()).thenReturn(PipelineTargetKind.GITHUB_ACTIONS);
            return pipeline;
        }

        @Bean
        GradingJobWriter writer() {
            return mock(GradingJobWriter.class);
        }

        @Bean
        DownloadFailures downloadFailures() {
            return mock(DownloadFailures.class);
        }

        @Bean
        ar.edu.utn.frc.tup.p4.grading.domain.port.DispatchMetrics dispatchMetrics() {
            return mock(ar.edu.utn.frc.tup.p4.grading.domain.port.DispatchMetrics.class);
        }

        @Bean
        ar.edu.utn.frc.tup.p4.grading.domain.port.PipelineTargets pipelineTargets() {
            return mock(ar.edu.utn.frc.tup.p4.grading.domain.port.PipelineTargets.class);
        }

        @Bean
        ar.edu.utn.frc.tup.p4.grading.usecase.PipelineTargetResolver pipelineTargetResolver() {
            return mock(ar.edu.utn.frc.tup.p4.grading.usecase.PipelineTargetResolver.class);
        }

        @Bean
        ar.edu.utn.frc.tup.p4.grading.usecase.PipelineRouter pipelineRouter(
                final ar.edu.utn.frc.tup.p4.grading.domain.port.PipelineTargets targets,
                final GradingPipeline pipeline) {
            return new ar.edu.utn.frc.tup.p4.grading.usecase.PipelineRouter(java.util.List.of(pipeline), targets);
        }

        @Bean
        ar.edu.utn.frc.tup.p4.grading.domain.port.GradingProfileCatalog profiles() {
            return mock(ar.edu.utn.frc.tup.p4.grading.domain.port.GradingProfileCatalog.class);
        }
    }

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(PropertiesConfig.class, PendingJobStepConfiguration.class)
            .withPropertyValues("app.grading.coordinator.enabled=true", "app.github.token=t",
                    "app.github.max-download-attempts=2", "app.github.backoff-initial-ms=500",
                    "app.github.backoff-multiplier=3", "app.github.backoff-max-ms=700");

    @Test
    void theDispatchPolicyUsesItsOwnBackoffNotTheGitHubOne() {
        final RetryPolicy policy = PendingJobStepConfiguration.dispatchPolicy(
                new DispatchRetryProperties(3, 20_000L, 4.0, 50_000L));

        assertThat(policy.next(0, null)).isEqualTo(new RetryOutcome.Wait(Duration.ofSeconds(20)));
        assertThat(policy.next(1, null)).isEqualTo(new RetryOutcome.Wait(Duration.ofSeconds(50)));
        assertThat(policy.next(3, null)).isInstanceOf(RetryOutcome.GiveUp.class);
    }

    @Test
    void theDownloadPolicyIgnoresTheDispatchBackoff() {
        runner.withPropertyValues("app.grading.dispatch.backoff-initial-ms=60000")
                .run(context -> assertThat(context.getBean(RetryPolicy.class).next(0, null))
                        .isEqualTo(new RetryOutcome.Wait(Duration.ofMillis(500))));
    }

    @Test
    void theRetryPolicyUsesTheConfiguredAttemptsAndBackoff() {
        runner.run(context -> {
            final RetryPolicy policy = context.getBean(RetryPolicy.class);

            assertThat(policy.next(0, null)).isEqualTo(new RetryOutcome.Wait(Duration.ofMillis(500)));
            assertThat(policy.next(1, null)).isEqualTo(new RetryOutcome.Wait(Duration.ofMillis(700)));
            assertThat(policy.next(2, null)).isInstanceOf(RetryOutcome.GiveUp.class);
        });
    }
}
