package ar.edu.utn.frc.tup.p4.grading.adapter;

import ar.edu.utn.frc.tup.p4.executions.domain.port.OutboxCleaner;
import ar.edu.utn.frc.tup.p4.grading.adapter.persistence.GradingJobRepository;
import java.time.Clock;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/** The retention sweeper is wired only when its switch is on (HU-1.2-T6, issue #398, issue #568). */
class RetentionSweeperWiringTest {

    private static final String ENABLED = "app.retention.enabled=";

    @Configuration(proxyBeanMethods = false)
    @Import({RetentionSweeper.class, RetentionConfiguration.class})
    static class SweeperConfig {

        @Bean
        GradingJobRepository gradingJobRepository() {
            return mock(GradingJobRepository.class);
        }

        @Bean
        OutboxCleaner outboxCleaner() {
            return mock(OutboxCleaner.class);
        }

        @Bean
        Clock clock() {
            return Clock.systemUTC();
        }
    }

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(SweeperConfig.class);

    @Test
    void withoutTheSwitchThereIsNoSweeper() {
        runner.run(context -> assertThat(context).doesNotHaveBean(RetentionSweeper.class));
    }

    @Test
    void withTheSwitchOffThereIsNoSweeper() {
        runner.withPropertyValues(ENABLED + "false")
                .run(context -> assertThat(context).doesNotHaveBean(RetentionSweeper.class));
    }

    @Test
    void withTheSwitchOnTheSweeperExists() {
        runner.withPropertyValues(ENABLED + "true")
                .run(context -> assertThat(context).hasSingleBean(RetentionSweeper.class));
    }

    @Configuration(proxyBeanMethods = false)
    @EnableScheduling
    @Import({RetentionSweeper.class, RetentionConfiguration.class})
    static class SchedulingConfig {

        static volatile CountDownLatch cycles = new CountDownLatch(Integer.MAX_VALUE);

        @Bean
        GradingJobRepository gradingJobRepository() {
            return mock(GradingJobRepository.class, invocation -> {
                if ("tryAcquireRetentionLock".equals(invocation.getMethod().getName())) {
                    return true;
                }
                if ("findTerminalForRetentionBackfill".equals(invocation.getMethod().getName())) {
                    cycles.countDown();
                    return List.of();
                }
                if ("expireTarballs".equals(invocation.getMethod().getName())) {
                    return 0;
                }
                return null;
            });
        }

        @Bean
        OutboxCleaner outboxCleaner() {
            return mock(OutboxCleaner.class);
        }

        @Bean
        Clock clock() {
            return Clock.systemUTC();
        }
    }

    @Test
    void whenEnabledTheSweeperRunsPeriodically() throws InterruptedException {
        SchedulingConfig.cycles = new CountDownLatch(2);
        new ApplicationContextRunner()
                .withUserConfiguration(SchedulingConfig.class)
                .withPropertyValues(ENABLED + "true", "app.retention.fixed-delay-ms=50")
                .run(context -> assertThat(SchedulingConfig.cycles.await(5, TimeUnit.SECONDS))
                        .as("the sweeper must run at least twice")
                        .isTrue());
    }

    @Configuration(proxyBeanMethods = false)
    @EnableTransactionManagement
    @Import({RetentionSweeper.class, RetentionConfiguration.class})
    static class TransactionalConfig {

        static final List<Boolean> ACTIVE = new CopyOnWriteArrayList<>();

        @Bean
        PlatformTransactionManager transactionManager() {
            return new GradingCoordinatorWiringTest.NoopTransactionManager();
        }

        @Bean
        GradingJobRepository gradingJobRepository() {
            return mock(GradingJobRepository.class, invocation -> {
                if ("tryAcquireRetentionLock".equals(invocation.getMethod().getName())) {
                    ACTIVE.add(TransactionSynchronizationManager.isActualTransactionActive());
                    return true;
                }
                if ("findTerminalForRetentionBackfill".equals(invocation.getMethod().getName())) {
                    ACTIVE.add(TransactionSynchronizationManager.isActualTransactionActive());
                    return List.of();
                }
                if ("expireTarballs".equals(invocation.getMethod().getName())) {
                    return 0;
                }
                return null;
            });
        }

        @Bean
        OutboxCleaner outboxCleaner() {
            return mock(OutboxCleaner.class);
        }

        @Bean
        Clock clock() {
            return Clock.systemUTC();
        }
    }

    @Test
    void eachBatchRunsInsideABoundedTransaction() {
        TransactionalConfig.ACTIVE.clear();
        new ApplicationContextRunner()
                .withUserConfiguration(TransactionalConfig.class)
                .withPropertyValues(ENABLED + "true")
                .run(context -> {
                    context.getBean(RetentionSweeper.class).runCycle();
                    assertThat(TransactionalConfig.ACTIVE).containsExactly(true, true, true);
                });
    }
}
