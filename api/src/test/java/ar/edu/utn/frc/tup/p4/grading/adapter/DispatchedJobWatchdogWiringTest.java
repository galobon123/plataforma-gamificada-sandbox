package ar.edu.utn.frc.tup.p4.grading.adapter;

import ar.edu.utn.frc.tup.p4.grading.domain.port.DispatchedGradingJobs;
import ar.edu.utn.frc.tup.p4.grading.domain.port.GradingJobWriter;
import ar.edu.utn.frc.tup.p4.grading.domain.port.GradingPipeline;
import ar.edu.utn.frc.tup.p4.grading.usecase.JobTimeoutStep;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;

import java.time.Clock;
import java.util.List;

import static java.util.concurrent.TimeUnit.SECONDS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.Mockito.mock;

/** The watchdog is wired only when its switches are on (HU-2.4-T1, HU-2.4-T5). */
class DispatchedJobWatchdogWiringTest {

    private static final String ENABLED = "app.grading.coordinator.enabled=";
    private static final String TIMEOUT_CHECK_ENABLED = "app.grading.coordinator.dispatched-timeout-check-enabled=";

    @TestConfiguration(proxyBeanMethods = false)
    @EnableConfigurationProperties(GradingCoordinatorProperties.class)
    @Import(DispatchedJobWatchdog.class)
    static class WatchdogConfig {

        @Bean
        Clock clock() {
            return Clock.systemUTC();
        }

        @Bean
        JobTimeoutStep jobTimeoutStep() {
            return mock(JobTimeoutStep.class);
        }

        @Bean
        DispatchedGradingJobs dispatchedGradingJobs() {
            return (threshold, batchSize) -> List.of();
        }
    }

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(WatchdogConfig.class);

    @Test
    void withoutTheSwitchThereIsNoWatchdog() {
        runner.run(context -> assertThat(context).doesNotHaveBean(DispatchedJobWatchdog.class));
    }

    @Test
    void withTheSwitchOffThereIsNoWatchdog() {
        runner.withPropertyValues(ENABLED + "false")
                .run(context -> assertThat(context).doesNotHaveBean(DispatchedJobWatchdog.class));
    }

    @Test
    void withTheSwitchOnTheWatchdogExists() {
        runner.withPropertyValues(ENABLED + "true")
                .run(context -> assertThat(context).hasSingleBean(DispatchedJobWatchdog.class));
    }

    @Test
    void withTheDispatchedTimeoutSwitchOffThereIsNoWatchdog() {
        runner.withPropertyValues(ENABLED + "true", TIMEOUT_CHECK_ENABLED + "false")
                .run(context -> assertThat(context).doesNotHaveBean(DispatchedJobWatchdog.class));
    }

    @TestConfiguration(proxyBeanMethods = false)
    @EnableScheduling
    @EnableConfigurationProperties(GradingCoordinatorProperties.class)
    @Import({DispatchedJobWatchdog.class, RecordingScheduler.class})
    static class SchedulingConfig {

        @Bean
        Clock clock() {
            return Clock.systemUTC();
        }

        @Bean
        JobTimeoutStep jobTimeoutStep() {
            return mock(JobTimeoutStep.class);
        }

        @Bean
        DispatchedGradingJobs dispatchedGradingJobs(final RecordingScheduler recorder) {
            return (threshold, batchSize) -> {
                recorder.recordCall(batchSize);
                return List.of();
            };
        }
    }

    @Test
    void whenEnabledTheWatchdogRunsPeriodicallyWithTheConfiguredBatchSize() {
        new ApplicationContextRunner()
                .withUserConfiguration(SchedulingConfig.class)
                .withPropertyValues(
                        ENABLED + "true",
                        "app.grading.coordinator.dispatched-sweep-delay-ms=50",
                        "app.grading.coordinator.dispatched-batch-size=4")
                .run(context -> {
                    RecordingScheduler recorder = context.getBean(RecordingScheduler.class);
                    await().atMost(5, SECONDS).untilAsserted(() -> {
                        assertThat(recorder.calls()).hasSizeGreaterThanOrEqualTo(2);
                        assertThat(recorder.calls()).containsOnly(4);
                    });
                });
    }

    @TestConfiguration(proxyBeanMethods = false)
    @EnableScheduling
    @EnableConfigurationProperties(GradingCoordinatorProperties.class)
    @Import({DispatchedJobWatchdog.class, RecordingScheduler.class})
    static class FailingFirstCallConfig {

        @Bean
        Clock clock() {
            return Clock.systemUTC();
        }

        @Bean
        JobTimeoutStep jobTimeoutStep() {
            return mock(JobTimeoutStep.class);
        }

        @Bean
        DispatchedGradingJobs dispatchedGradingJobs(final RecordingScheduler recorder) {
            return (threshold, batchSize) -> {
                if (recorder.recordCall(batchSize) == 1) {
                    throw new IllegalStateException("transient port failure");
                }
                return List.of();
            };
        }
    }

    @Test
    void aPortFailureDoesNotStopTheLoop() {
        new ApplicationContextRunner()
                .withUserConfiguration(FailingFirstCallConfig.class)
                .withPropertyValues(
                        ENABLED + "true",
                        "app.grading.coordinator.dispatched-sweep-delay-ms=50")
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

    @TestConfiguration(proxyBeanMethods = false)
    @EnableTransactionManagement
    @EnableConfigurationProperties(GradingCoordinatorProperties.class)
    @Import({DispatchedJobWatchdog.class, RecordingScheduler.class})
    static class TransactionalConfig {

        @Bean
        Clock clock() {
            return Clock.systemUTC();
        }

        @Bean
        PlatformTransactionManager transactionManager() {
            return new NoopTransactionManager();
        }

        @Bean
        JobTimeoutStep jobTimeoutStep() {
            return mock(JobTimeoutStep.class);
        }

        @Bean
        DispatchedGradingJobs dispatchedGradingJobs(final RecordingScheduler recorder) {
            return (threshold, batchSize) -> {
                recorder.recordTransaction();
                return List.of();
            };
        }
    }

    @Test
    void aSweepRunsWithoutAnOuterTransactionSoUpdatesCommitIndependently() {
        new ApplicationContextRunner()
                .withUserConfiguration(TransactionalConfig.class)
                .withPropertyValues(ENABLED + "true")
                .run(context -> {
                    context.getBean(DispatchedJobWatchdog.class).sweepStaleDispatched();
                    assertThat(context.getBean(RecordingScheduler.class).transactions()).containsExactly(false);
                });
    }

    @TestConfiguration(proxyBeanMethods = false)
    @EnableConfigurationProperties(GradingCoordinatorProperties.class)
    @Import({DispatchedJobWatchdog.class, JobTimeoutConfiguration.class})
    static class RealStepConfig {

        @Bean
        Clock clock() {
            return Clock.systemUTC();
        }

        @Bean
        DispatchedGradingJobs dispatchedGradingJobs() {
            return (threshold, batchSize) -> List.of();
        }

        @Bean
        GradingJobWriter writer() {
            return mock(GradingJobWriter.class);
        }

        @Bean
        GradingPipeline pipeline() {
            final GradingPipeline pipeline = mock(GradingPipeline.class);
            org.mockito.Mockito.when(pipeline.kind())
                    .thenReturn(ar.edu.utn.frc.tup.p4.grading.domain.target.PipelineTargetKind.GITHUB_ACTIONS);
            return pipeline;
        }
        @Bean
        ar.edu.utn.frc.tup.p4.grading.domain.port.PipelineTargets pipelineTargets() {
            return org.mockito.Mockito.mock(
                    ar.edu.utn.frc.tup.p4.grading.domain.port.PipelineTargets.class);
        }

        @Bean
        ar.edu.utn.frc.tup.p4.grading.usecase.PipelineTargetResolver pipelineTargetResolver() {
            return mock(ar.edu.utn.frc.tup.p4.grading.usecase.PipelineTargetResolver.class);
        }

    }

    @Test
    void whenEnabledTheRealStepIsWiredIntoTheWatchdog() {
        new ApplicationContextRunner()
                .withUserConfiguration(RealStepConfig.class)
                .withPropertyValues(ENABLED + "true")
                .run(context -> assertThat(context).hasSingleBean(JobTimeoutStep.class)
                        .hasSingleBean(DispatchedJobWatchdog.class));
    }

    @Test
    void whenDisabledTheRealStepIsNotWired() {
        new ApplicationContextRunner()
                .withUserConfiguration(RealStepConfig.class)
                .run(context -> assertThat(context).doesNotHaveBean(JobTimeoutStep.class));
    }
}
