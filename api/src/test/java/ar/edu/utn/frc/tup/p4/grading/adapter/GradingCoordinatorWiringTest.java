package ar.edu.utn.frc.tup.p4.grading.adapter;

import ar.edu.utn.frc.tup.p4.grading.domain.GradingJob;
import ar.edu.utn.frc.tup.p4.grading.domain.port.PendingGradingJobs;
import ar.edu.utn.frc.tup.p4.grading.usecase.PendingJobStep;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.IntFunction;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;

import static java.util.concurrent.TimeUnit.SECONDS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.Mockito.mock;

/** The coordinator is wired only when its switch is on. */
class GradingCoordinatorWiringTest {

    private static final String ENABLED = "app.grading.coordinator.enabled=";

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(GradingCoordinatorProperties.class)
    @Import(GradingCoordinator.class)
    static class CoordinatorConfig {

        @Bean
        PlatformTransactionManager transactionManager() {
            return new NoopTransactionManager();
        }

        @Bean
        PendingJobStep pendingJobStep() {
            return mock(PendingJobStep.class);
        }

        @Bean
        PendingGradingJobs pendingGradingJobs() {
            return listing(batchSize -> List.of());
        }
    }

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(CoordinatorConfig.class);

    @Test
    void withoutTheSwitchThereIsNoCoordinator() {
        runner.run(context -> assertThat(context).doesNotHaveBean(GradingCoordinator.class));
    }

    @Test
    void withTheSwitchOffThereIsNoCoordinator() {
        runner.withPropertyValues(ENABLED + "false")
                .run(context -> assertThat(context).doesNotHaveBean(GradingCoordinator.class));
    }

    @Test
    void withTheSwitchOnTheCoordinatorExists() {
        runner.withPropertyValues(ENABLED + "true")
                .run(context -> assertThat(context).hasSingleBean(GradingCoordinator.class));
    }

    @Configuration(proxyBeanMethods = false)
    @EnableScheduling
    @EnableConfigurationProperties(GradingCoordinatorProperties.class)
    @Import({GradingCoordinator.class, RecordingScheduler.class})
    static class SchedulingConfig {

        @Bean
        PlatformTransactionManager transactionManager() {
            return new NoopTransactionManager();
        }

        @Bean
        PendingJobStep pendingJobStep() {
            return mock(PendingJobStep.class);
        }

        @Bean
        PendingGradingJobs pendingGradingJobs(final RecordingScheduler recorder) {
            return listing(batchSize -> {
                recorder.recordCall(batchSize);
                return List.of();
            });
        }
    }

    @Test
    void whenEnabledTheCoordinatorRunsPeriodicallyWithTheConfiguredBatchSize() {
        new ApplicationContextRunner()
                .withUserConfiguration(SchedulingConfig.class)
                .withPropertyValues(ENABLED + "true",
                        "app.grading.coordinator.fixed-delay-ms=50",
                        "app.grading.coordinator.batch-size=4")
                .run(context -> {
                    RecordingScheduler recorder = context.getBean(RecordingScheduler.class);
                    await().atMost(5, SECONDS).untilAsserted(() -> {
                        assertThat(recorder.calls()).hasSizeGreaterThanOrEqualTo(2);
                        assertThat(recorder.calls()).containsOnly(4);
                    });
                });
    }

    @Configuration(proxyBeanMethods = false)
    @EnableScheduling
    @EnableConfigurationProperties(GradingCoordinatorProperties.class)
    @Import({GradingCoordinator.class, RecordingScheduler.class})
    static class FailingFirstCallConfig {

        @Bean
        PlatformTransactionManager transactionManager() {
            return new NoopTransactionManager();
        }

        @Bean
        PendingJobStep pendingJobStep() {
            return mock(PendingJobStep.class);
        }

        @Bean
        PendingGradingJobs pendingGradingJobs(final RecordingScheduler recorder) {
            return listing(batchSize -> {
                if (recorder.recordCall(batchSize) == 1) {
                    throw new IllegalStateException("transient port failure");
                }
                return List.of();
            });
        }
    }

    @Test
    void aPortFailureDoesNotStopTheLoop() {
        new ApplicationContextRunner()
                .withUserConfiguration(FailingFirstCallConfig.class)
                .withPropertyValues(ENABLED + "true", "app.grading.coordinator.fixed-delay-ms=50")
                .run(context -> {
                    RecordingScheduler recorder = context.getBean(RecordingScheduler.class);
                    await().atMost(5, SECONDS).untilAsserted(() ->
                            assertThat(recorder.calls()).hasSizeGreaterThanOrEqualTo(3));
                });
    }

    /** No-op transaction manager: only the transactional boundary matters here. */
    static class NoopTransactionManager extends AbstractPlatformTransactionManager {

        @Override
        protected Object doGetTransaction() {
            return new Object();
        }

        @Override
        protected void doBegin(final Object transaction, final org.springframework.transaction.TransactionDefinition definition) {
            // nothing to open
        }

        @Override
        protected void doCommit(final DefaultTransactionStatus status) {
            // nothing to commit
        }

        @Override
        protected void doRollback(final DefaultTransactionStatus status) {
            // nothing to roll back
        }
    }

    @Configuration(proxyBeanMethods = false)
    @EnableTransactionManagement
    @EnableConfigurationProperties(GradingCoordinatorProperties.class)
    @Import({GradingCoordinator.class, RecordingScheduler.class})
    static class TransactionalConfig {

        @Bean
        PlatformTransactionManager transactionManager() {
            return new NoopTransactionManager();
        }

        @Bean
        PendingJobStep pendingJobStep() {
            return mock(PendingJobStep.class);
        }

        @Bean
        PendingGradingJobs pendingGradingJobs(final RecordingScheduler recorder) {
            return new PendingGradingJobs() {
                @Override
                public List<GradingJob> fetchPending(final int batchSize) {
                    recorder.recordTransaction();
                    return List.of(GradingJob.pending(1L, UUID.randomUUID()));
                }

                @Override
                public Optional<GradingJob> claim(final long jobId, final int observedRetryCount,
                                                  final int observedDispatchRetryCount) {
                    recorder.recordTransaction();
                    return Optional.empty();
                }
            };
        }
    }

    @Test
    void theListingAndEveryPerJobClaimRunInsideATransaction() {
        new ApplicationContextRunner()
                .withUserConfiguration(TransactionalConfig.class)
                .withPropertyValues(ENABLED + "true")
                .run(context -> {
                    context.getBean(GradingCoordinator.class).runCycle();
                    assertThat(context.getBean(RecordingScheduler.class).transactions()).containsExactly(true, true);
                });
    }

    @Test
    void transactionRecordingsAreIsolatedBetweenContexts() {
        ApplicationContextRunner contexts = new ApplicationContextRunner()
                .withUserConfiguration(TransactionalConfig.class)
                .withPropertyValues(ENABLED + "true");
        contexts.run(first -> {
            first.getBean(GradingCoordinator.class).runCycle();
            RecordingScheduler firstRecording = first.getBean(RecordingScheduler.class);
            assertThat(firstRecording.transactions()).containsExactly(true, true);
            contexts.run(second -> {
                second.getBean(GradingCoordinator.class).runCycle();
                assertThat(firstRecording.transactions()).containsExactly(true, true);
                assertThat(second.getBean(RecordingScheduler.class).transactions()).containsExactly(true, true);
            });
        });
    }

    @Configuration(proxyBeanMethods = false)
    @Import({GradingCoordinator.class, PendingJobStepConfiguration.class})
    @EnableConfigurationProperties({
            GradingCoordinatorProperties.class,
            ar.edu.utn.frc.tup.p4.grading.adapter.github.GitHubProperties.class})
    static class RealStepConfig {

        @Bean
        PlatformTransactionManager transactionManager() {
            return new NoopTransactionManager();
        }

        @Bean
        PendingGradingJobs pendingGradingJobs() {
            return listing(batchSize -> List.of());
        }

        @Bean
        ar.edu.utn.frc.tup.p4.grading.domain.port.GitHubContentsClient contentsClient() {
            return ref -> new byte[0];
        }

        @Bean
        ar.edu.utn.frc.tup.p4.grading.domain.config.GradingConfigParser parser() {
            return ar.edu.utn.frc.tup.p4.grading.GradingProfileFixtures.parser();
        }

        @Bean
        ar.edu.utn.frc.tup.p4.grading.domain.port.GradingPipeline pipeline() {
            return new FakeGradingPipeline();
        }

        @Bean
        ar.edu.utn.frc.tup.p4.grading.domain.port.GradingJobWriter writer() {
            return mock(ar.edu.utn.frc.tup.p4.grading.domain.port.GradingJobWriter.class);
        }

        @Bean
        ar.edu.utn.frc.tup.p4.grading.domain.port.DownloadFailures downloadFailures() {
            return () -> { };
        }

        @Bean
        ar.edu.utn.frc.tup.p4.grading.domain.port.DispatchMetrics dispatchMetrics() {
            return (kind, outcome) -> { };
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
                final ar.edu.utn.frc.tup.p4.grading.domain.port.GradingPipeline pipeline) {
            return new ar.edu.utn.frc.tup.p4.grading.usecase.PipelineRouter(List.of(pipeline), targets);
        }

        @Bean
        ar.edu.utn.frc.tup.p4.grading.domain.port.GradingProfileCatalog profiles() {
            return mock(ar.edu.utn.frc.tup.p4.grading.domain.port.GradingProfileCatalog.class);
        }
    }

    @Test
    void whenEnabledTheRealStepIsWiredIntoTheCoordinator() {
        new ApplicationContextRunner()
                .withUserConfiguration(RealStepConfig.class)
                .withPropertyValues(ENABLED + "true", "app.github.token=t")
                .run(context -> assertThat(context).hasSingleBean(PendingJobStep.class)
                        .hasSingleBean(GradingCoordinator.class));
    }

    @Test
    void whenDisabledTheRealStepIsNotWired() {
        new ApplicationContextRunner()
                .withUserConfiguration(RealStepConfig.class)
                .withPropertyValues("app.github.token=t")
                .run(context -> assertThat(context).doesNotHaveBean(PendingJobStep.class));
    }

    /** A port that lists with {@code fetch} and never manages to claim a job. */
    private static PendingGradingJobs listing(final IntFunction<List<GradingJob>> fetch) {
        return new PendingGradingJobs() {
            @Override
            public List<GradingJob> fetchPending(final int batchSize) {
                return fetch.apply(batchSize);
            }

            @Override
            public Optional<GradingJob> claim(final long jobId, final int observedRetryCount,
                                              final int observedDispatchRetryCount) {
                return Optional.empty();
            }
        };
    }
}
