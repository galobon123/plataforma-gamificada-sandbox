package ar.edu.utn.frc.tup.p4.grading.adapter;

import ar.edu.utn.frc.tup.p4.executions.adapter.OutboxRelay;
import ar.edu.utn.frc.tup.p4.executions.adapter.persistence.SpringDataOutboxRepository;
import ar.edu.utn.frc.tup.p4.executions.domain.PublishOutcome;
import ar.edu.utn.frc.tup.p4.executions.domain.port.ExecutionCompletedEventPublisher;
import ar.edu.utn.frc.tup.p4.grading.domain.GradingJob;
import ar.edu.utn.frc.tup.p4.grading.domain.port.DispatchedGradingJobs;
import ar.edu.utn.frc.tup.p4.grading.domain.port.PendingGradingJobs;
import ar.edu.utn.frc.tup.p4.grading.domain.port.RunningGradingJobs;
import ar.edu.utn.frc.tup.p4.grading.usecase.JobRunningTimeoutStep;
import ar.edu.utn.frc.tup.p4.grading.usecase.JobTimeoutStep;
import ar.edu.utn.frc.tup.p4.grading.usecase.PendingJobStep;
import ar.edu.utn.frc.tup.p4.messaging.events.ExecutionCompletedData;
import ar.edu.utn.frc.tup.p4.messaging.events.ExecutionCompletedEvent;
import ar.edu.utn.frc.tup.p4.testbuilder.OutboxMessageEntityTestBuilder;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.task.TaskSchedulingAutoConfiguration;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.transaction.PlatformTransactionManager;

import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Properties;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Issue #546: con una caída del broker (el publicador del relay se queda esperando), el
 * coordinador y los dos watchdogs reales siguen completando ciclos. Levanta el scheduler de Spring
 * Boot con la propiedad de pool de {@code application.properties} de main y los beans reales de
 * {@link GradingCoordinator}, {@link DispatchedJobWatchdog}, {@link RunningJobWatchdog} y
 * {@link OutboxRelay}; solo los puertos de lectura y los pasos son dobles que cuentan llamadas.
 * Con un pool de un hilo (el default anterior) el mismo escenario deja a las tres tareas sin correr.
 */
class SchedulerIsolationIntegrationTest {

    private static final Path MAIN_PROPERTIES = Path.of("src", "main", "resources", "application.properties");

    private static final String POOL_SIZE = "spring.task.scheduling.pool.size";

    /** Cantidad de ciclos que cada tarea tiene que completar mientras el relay sigue bloqueado. */
    private static final int CYCLES = 3;

    private final AtomicInteger coordinatorCycles = new AtomicInteger();
    private final AtomicInteger dispatchedSweeps = new AtomicInteger();
    private final AtomicInteger runningSweeps = new AtomicInteger();
    private final CountDownLatch relayInsideKafka = new CountDownLatch(1);
    private final CountDownLatch brokerBack = new CountDownLatch(1);

    @Configuration(proxyBeanMethods = false)
    @EnableScheduling
    @EnableConfigurationProperties(GradingCoordinatorProperties.class)
    @Import({GradingCoordinator.class, DispatchedJobWatchdog.class, RunningJobWatchdog.class, OutboxRelay.class})
    static class RealTasks {

        @Bean
        Clock clock() {
            return Clock.systemUTC();
        }

        @Bean
        PlatformTransactionManager transactionManager() {
            return mock(PlatformTransactionManager.class);
        }

        @Bean
        ObjectMapper objectMapper() {
            return new ObjectMapper();
        }

        @Bean
        PendingJobStep pendingJobStep() {
            return mock(PendingJobStep.class);
        }

        @Bean
        JobTimeoutStep jobTimeoutStep() {
            return mock(JobTimeoutStep.class);
        }

        @Bean
        JobRunningTimeoutStep jobRunningTimeoutStep() {
            return mock(JobRunningTimeoutStep.class);
        }
    }

    private ApplicationContextRunner runner(final String poolSize) {
        final String eventJson = eventJson();
        return new ApplicationContextRunner()
                .withUserConfiguration(RealTasks.class)
                .withConfiguration(AutoConfigurations.of(TaskSchedulingAutoConfiguration.class))
                .withBean(PendingGradingJobs.class, this::countingPendingJobs)
                .withBean(DispatchedGradingJobs.class, () -> (threshold, batchSize) -> {
                    dispatchedSweeps.incrementAndGet();
                    return List.of();
                })
                .withBean(RunningGradingJobs.class, () -> (now, marginSeconds) -> {
                    runningSweeps.incrementAndGet();
                    return List.of();
                })
                .withBean(SpringDataOutboxRepository.class, () -> pendingOutbox(eventJson))
                .withBean(ExecutionCompletedEventPublisher.class, () -> this::publishWhileBrokerIsDown)
                .withPropertyValues(
                        POOL_SIZE + "=" + poolSize,
                        "app.grading.coordinator.enabled=true",
                        "app.grading.coordinator.fixed-delay-ms=50",
                        "app.grading.coordinator.dispatched-sweep-delay-ms=50",
                        "app.grading.coordinator.running-sweep-delay-ms=50",
                        "app.outbox.relay.fixed-delay-ms=50");
    }

    @Test
    @DisplayName("con el pool de main, coordinador y watchdogs completan ciclos mientras el relay espera a Kafka")
    void withTheMainPoolTheRealTasksKeepRunningWhileTheRelayIsBlocked() {
        runner(mainPoolSize()).run(context -> {
            try {
                assertThat(context).hasNotFailed();
                assertThat(relayInsideKafka.await(5, TimeUnit.SECONDS)).as("el relay quedó dentro de Kafka").isTrue();
                final int coordinator = coordinatorCycles.get();
                final int dispatched = dispatchedSweeps.get();
                final int running = runningSweeps.get();

                await().atMost(5, TimeUnit.SECONDS).untilAsserted(() -> {
                    assertThat(coordinatorCycles.get()).as("coordinador").isGreaterThanOrEqualTo(coordinator + CYCLES);
                    assertThat(dispatchedSweeps.get()).as("watchdog DISPATCHED").isGreaterThanOrEqualTo(dispatched + CYCLES);
                    assertThat(runningSweeps.get()).as("watchdog RUNNING").isGreaterThanOrEqualTo(running + CYCLES);
                });
            } finally {
                brokerBack.countDown();
            }
        });
    }

    @Test
    @DisplayName("con un pool de un hilo (default anterior) el relay bloqueado deja sin correr a las demás tareas")
    void withASingleThreadTheBlockedRelayStarvesTheRealTasks() {
        runner("1").run(context -> {
            try {
                assertThat(relayInsideKafka.await(5, TimeUnit.SECONDS)).as("el relay quedó dentro de Kafka").isTrue();
                final int coordinator = coordinatorCycles.get();
                final int dispatched = dispatchedSweeps.get();
                final int running = runningSweeps.get();

                TimeUnit.MILLISECONDS.sleep(600);

                assertThat(coordinatorCycles.get()).as("coordinador").isEqualTo(coordinator);
                assertThat(dispatchedSweeps.get()).as("watchdog DISPATCHED").isEqualTo(dispatched);
                assertThat(runningSweeps.get()).as("watchdog RUNNING").isEqualTo(running);
            } finally {
                brokerBack.countDown();
            }
        });
    }

    private PendingGradingJobs countingPendingJobs() {
        return new PendingGradingJobs() {
            @Override
            public List<GradingJob> fetchPending(final int batchSize) {
                coordinatorCycles.incrementAndGet();
                return List.of();
            }

            @Override
            public Optional<GradingJob> claim(final long jobId, final int observedRetryCount,
                                              final int observedDispatchRetryCount) {
                return Optional.empty();
            }
        };
    }

    private PublishOutcome publishWhileBrokerIsDown(final String executionId, final String payloadJson,
                                                    final String organizationId, final String traceparent,
                                                    final String requestId) {
        relayInsideKafka.countDown();
        try {
            brokerBack.await(30, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        return PublishOutcome.BROKER_UNAVAILABLE;
    }

    private static SpringDataOutboxRepository pendingOutbox(final String eventJson) {
        final SpringDataOutboxRepository repository = mock(SpringDataOutboxRepository.class);
        final UUID id = UUID.randomUUID();
        when(repository.findPendingOrderedByCreatedAtSkipLocked(eq(100), any(Instant.class))).thenReturn(List.of(
                OutboxMessageEntityTestBuilder.pending(id, "ExecutionCompleted", eventJson)));
        return repository;
    }

    private static String eventJson() {
        try {
            final String executionId = UUID.randomUUID().toString();
            return new ObjectMapper().writeValueAsString(ExecutionCompletedEvent.create(
                    new ExecutionCompletedData(executionId, "idem", "student-1", "course-1", "COMPLETED")));
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    /** El pool que fija main: el classpath de test reemplaza el application.properties, así que se lee de disco. */
    private static String mainPoolSize() {
        final Properties properties = new Properties();
        try (Reader reader = Files.newBufferedReader(MAIN_PROPERTIES, StandardCharsets.UTF_8)) {
            properties.load(reader);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        return properties.getProperty(POOL_SIZE);
    }
}
