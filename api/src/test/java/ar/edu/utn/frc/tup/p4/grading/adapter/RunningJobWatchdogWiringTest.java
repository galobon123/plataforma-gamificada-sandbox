package ar.edu.utn.frc.tup.p4.grading.adapter;

import ar.edu.utn.frc.tup.p4.grading.domain.GradingJob;
import ar.edu.utn.frc.tup.p4.grading.domain.port.GradingJobWriter;
import ar.edu.utn.frc.tup.p4.grading.domain.port.GradingPipeline;
import ar.edu.utn.frc.tup.p4.grading.domain.port.RunningGradingJobs;
import ar.edu.utn.frc.tup.p4.grading.usecase.JobRunningTimeoutStep;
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

import java.time.Clock;
import java.time.Instant;
import java.util.List;

import static java.util.concurrent.TimeUnit.SECONDS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.Mockito.mock;

/** The watchdog is wired only when its switch is on (HU-2.4-T2). */
class RunningJobWatchdogWiringTest {

    private static final String ENABLED = "app.grading.coordinator.enabled=";
    private static final String TIMEOUT_CHECK_ENABLED = "app.grading.coordinator.running-timeout-check-enabled=";

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(GradingCoordinatorProperties.class)
    @Import(RunningJobWatchdog.class)
    static class WatchdogConfig {

        @Bean
        Clock clock() {
            return Clock.systemUTC();
        }

        @Bean
        JobRunningTimeoutStep jobRunningTimeoutStep() {
            return mock(JobRunningTimeoutStep.class);
        }

        @Bean
        RunningGradingJobs runningGradingJobs() {
            return (now, marginSeconds) -> List.of();
        }
    }

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(WatchdogConfig.class);

    @Test
    void withoutTheSwitchThereIsNoWatchdog() {
        runner.run(context -> assertThat(context).doesNotHaveBean(RunningJobWatchdog.class));
    }

    @Test
    void withTheSwitchOffThereIsNoWatchdog() {
        runner.withPropertyValues(ENABLED + "false")
                .run(context -> assertThat(context).doesNotHaveBean(RunningJobWatchdog.class));
    }

    @Test
    void withTheSwitchOnTheWatchdogExists() {
        runner.withPropertyValues(ENABLED + "true")
                .run(context -> assertThat(context).hasSingleBean(RunningJobWatchdog.class));
    }

    @Test
    void withTheRunningTimeoutSwitchOffThereIsNoWatchdog() {
        runner.withPropertyValues(ENABLED + "true", TIMEOUT_CHECK_ENABLED + "false")
                .run(context -> assertThat(context).doesNotHaveBean(RunningJobWatchdog.class));
    }

    @Configuration(proxyBeanMethods = false)
    @EnableScheduling
    @EnableConfigurationProperties(GradingCoordinatorProperties.class)
    @Import({RunningJobWatchdog.class, RecordingScheduler.class})
    static class LimitConfig {

        @Bean
        Clock clock() {
            return Clock.systemUTC();
        }

        @Bean
        JobRunningTimeoutStep jobRunningTimeoutStep() {
            return mock(JobRunningTimeoutStep.class);
        }

        @Bean
        RunningGradingJobs runningGradingJobs(final RecordingScheduler recorder) {
            return new RunningGradingJobs() {
                @Override
                public List<GradingJob> fetchStaleRunning(final Instant now, final int marginSeconds) {
                    return List.of();
                }

                @Override
                public List<GradingJob> fetchStaleRunning(final Instant now, final int marginSeconds,
                                                          final int limit) {
                    recorder.recordCall(limit);
                    return List.of();
                }
            };
        }
    }

    @Test
    void whenEnabledTheWatchdogReadsTheConfiguredBatchSize() {
        new ApplicationContextRunner()
                .withUserConfiguration(LimitConfig.class)
                .withPropertyValues(
                        ENABLED + "true",
                        "app.grading.coordinator.running-sweep-delay-ms=50",
                        "app.grading.coordinator.running-batch-size=7")
                .run(context -> {
                    RecordingScheduler recorder = context.getBean(RecordingScheduler.class);
                    await().atMost(5, SECONDS).untilAsserted(() -> {
                        assertThat(recorder.calls()).hasSizeGreaterThanOrEqualTo(2);
                        assertThat(recorder.calls()).containsOnly(7);
                    });
                });
    }

    @Configuration(proxyBeanMethods = false)
    @EnableScheduling
    @EnableConfigurationProperties(GradingCoordinatorProperties.class)
    @Import({RunningJobWatchdog.class, RecordingScheduler.class})
    static class SchedulingConfig {

        @Bean
        Clock clock() {
            return Clock.systemUTC();
        }

        @Bean
        JobRunningTimeoutStep jobRunningTimeoutStep() {
            return mock(JobRunningTimeoutStep.class);
        }

        @Bean
        RunningGradingJobs runningGradingJobs(final RecordingScheduler recorder) {
            return (now, marginSeconds) -> {
                recorder.recordCall(marginSeconds);
                return List.of();
            };
        }
    }

    @Test
    void whenEnabledTheWatchdogRunsPeriodicallyWithTheConfiguredMargin() {
        new ApplicationContextRunner()
                .withUserConfiguration(SchedulingConfig.class)
                .withPropertyValues(
                        ENABLED + "true",
                        "app.grading.coordinator.running-sweep-delay-ms=50",
                        "app.grading.coordinator.running-timeout-margin-seconds=45")
                .run(context -> {
                    RecordingScheduler recorder = context.getBean(RecordingScheduler.class);
                    await().atMost(5, SECONDS).untilAsserted(() -> {
                        assertThat(recorder.calls()).hasSizeGreaterThanOrEqualTo(2);
                        assertThat(recorder.calls()).containsOnly(45);
                    });
                });
    }

    @Configuration(proxyBeanMethods = false)
    @EnableScheduling
    @EnableConfigurationProperties(GradingCoordinatorProperties.class)
    @Import({RunningJobWatchdog.class, RecordingScheduler.class})
    static class FailingFirstCallConfig {

        @Bean
        Clock clock() {
            return Clock.systemUTC();
        }

        @Bean
        JobRunningTimeoutStep jobRunningTimeoutStep() {
            return mock(JobRunningTimeoutStep.class);
        }

        @Bean
        RunningGradingJobs runningGradingJobs(final RecordingScheduler recorder) {
            return (now, marginSeconds) -> {
                if (recorder.recordCall(marginSeconds) == 1) {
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
                        "app.grading.coordinator.running-sweep-delay-ms=50")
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
    @Import({RunningJobWatchdog.class, RecordingScheduler.class})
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
        JobRunningTimeoutStep jobRunningTimeoutStep() {
            return mock(JobRunningTimeoutStep.class);
        }

        @Bean
        RunningGradingJobs runningGradingJobs(final RecordingScheduler recorder) {
            return (now, marginSeconds) -> {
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
                    context.getBean(RunningJobWatchdog.class).sweepStaleRunning();
                    assertThat(context.getBean(RecordingScheduler.class).transactions()).containsExactly(false);
                });
    }

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(GradingCoordinatorProperties.class)
    @Import({RunningJobWatchdog.class, JobTimeoutConfiguration.class})
    static class RealStepConfig {

        @Bean
        Clock clock() {
            return Clock.systemUTC();
        }

        @Bean
        RunningGradingJobs runningGradingJobs() {
            return (now, marginSeconds) -> List.of();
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
            return org.mockito.Mockito.mock(ar.edu.utn.frc.tup.p4.grading.usecase.PipelineTargetResolver.class);
        }
    }

    @Test
    void whenEnabledTheRealStepIsWiredIntoTheWatchdog() {
        new ApplicationContextRunner()
                .withUserConfiguration(RealStepConfig.class)
                .withPropertyValues(ENABLED + "true")
                .run(context -> assertThat(context).hasSingleBean(JobRunningTimeoutStep.class)
                        .hasSingleBean(RunningJobWatchdog.class));
    }

    @Test
    void whenDisabledTheRealStepIsNotWired() {
        new ApplicationContextRunner()
                .withUserConfiguration(RealStepConfig.class)
                .run(context -> assertThat(context).doesNotHaveBean(JobRunningTimeoutStep.class));
    }
}
