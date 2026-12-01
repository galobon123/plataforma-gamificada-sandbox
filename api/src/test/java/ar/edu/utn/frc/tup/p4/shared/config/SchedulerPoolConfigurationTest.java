package ar.edu.utn.frc.tup.p4.shared.config;

import ar.edu.utn.frc.tup.p4.executions.adapter.OutboxRelay;
import ar.edu.utn.frc.tup.p4.executions.adapter.persistence.SpringDataOutboxRepository;
import ar.edu.utn.frc.tup.p4.executions.domain.PublishOutcome;
import ar.edu.utn.frc.tup.p4.executions.domain.port.ExecutionCompletedEventPublisher;
import ar.edu.utn.frc.tup.p4.messaging.events.ExecutionCompletedData;
import ar.edu.utn.frc.tup.p4.messaging.events.ExecutionCompletedEvent;
import ar.edu.utn.frc.tup.p4.testbuilder.OutboxMessageEntityTestBuilder;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.task.TaskSchedulingAutoConfiguration;
import org.springframework.boot.kafka.autoconfigure.KafkaAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.core.DefaultKafkaProducerFactory;
import org.springframework.kafka.core.ProducerFactory;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.springframework.transaction.PlatformTransactionManager;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.Properties;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Issue #546: los seis {@code @Scheduled} de la api no pueden compartir un único hilo, y el
 * productor de Kafka no puede bloquear el hilo del relay más allá del {@code confirm-timeout}.
 * El classpath de test reemplaza el {@code application.properties} de main, así que se lee el de
 * main desde disco y se aplica a un contexto real de Spring Boot.
 */
class SchedulerPoolConfigurationTest {

    private static final Path MAIN_PROPERTIES = Path.of("src", "main", "resources", "application.properties");

    /** Cantidad de métodos {@code @Scheduled} de la api (relay, coordinador, 2 watchdogs, retención, purga). */
    private static final int SCHEDULED_TASKS = 6;

    @Configuration(proxyBeanMethods = false)
    @EnableScheduling
    static class SchedulingEnabled {
    }

    private final ApplicationContextRunner schedulingRunner = new ApplicationContextRunner()
            .withUserConfiguration(SchedulingEnabled.class)
            .withConfiguration(AutoConfigurations.of(TaskSchedulingAutoConfiguration.class))
            .withPropertyValues(mainProperties("spring.task.scheduling."));

    private final ApplicationContextRunner kafkaRunner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(KafkaAutoConfiguration.class))
            .withPropertyValues(mainProperties("spring.kafka.producer."));

    @Test
    @DisplayName("main dimensiona el pool del scheduler entre 4 y 6 hilos")
    void mainSizesTheSchedulerPool() {
        schedulingRunner.run(context -> {
            final ThreadPoolTaskScheduler scheduler = context.getBean(ThreadPoolTaskScheduler.class);

            assertThat(scheduler.getScheduledThreadPoolExecutor().getCorePoolSize()).isBetween(4, SCHEDULED_TASKS);
            assertThat(scheduler.getThreadNamePrefix()).isEqualTo("sandbox-scheduler-");
        });
    }

    @Test
    @DisplayName("una tarea bloqueada (relay esperando a Kafka) no frena a las demás")
    void aBlockedTaskDoesNotStarveTheOthers() {
        schedulingRunner.run(context -> {
            final ThreadPoolTaskScheduler scheduler = context.getBean(ThreadPoolTaskScheduler.class);
            final CountDownLatch release = new CountDownLatch(1);
            final CountDownLatch otherTaskRan = new CountDownLatch(1);

            scheduler.execute(() -> awaitQuietly(release));
            scheduler.execute(otherTaskRan::countDown);

            try {
                assertThat(otherTaskRan.await(2, TimeUnit.SECONDS))
                        .as("la segunda tarea corre aunque la primera siga bloqueada")
                        .isTrue();
            } finally {
                release.countDown();
            }
        });
    }

    @Test
    @DisplayName("con el relay bloqueado esperando a Kafka, otra tarea programada sigue corriendo")
    void aRelayBlockedOnKafkaDoesNotStopTheOtherScheduledTasks() {
        schedulingRunner.run(context -> {
            final ThreadPoolTaskScheduler scheduler = context.getBean(ThreadPoolTaskScheduler.class);
            final CountDownLatch release = new CountDownLatch(1);
            final CountDownLatch relayInsideKafka = new CountDownLatch(1);
            final String executionId = UUID.randomUUID().toString();
            final SpringDataOutboxRepository repository = mock(SpringDataOutboxRepository.class);
            final ExecutionCompletedEventPublisher blockedPublisher = (id, payload, organizationId,
                                                                        traceparent, requestId) -> {
                relayInsideKafka.countDown();
                awaitQuietly(release);
                return PublishOutcome.BROKER_UNAVAILABLE;
            };
            final ObjectMapper mapper = new ObjectMapper();
            final OutboxRelay relay = new OutboxRelay(repository, blockedPublisher, mapper,
                    mock(PlatformTransactionManager.class), "producer", 100, 5);
            when(repository.findPendingOrderedByCreatedAtSkipLocked(eq(100), any(Instant.class))).thenReturn(List.of(
                    OutboxMessageEntityTestBuilder.pending(UUID.fromString(executionId), "ExecutionCompleted",
                            mapper.writeValueAsString(ExecutionCompletedEvent.create(new ExecutionCompletedData(
                                    executionId, "idem", "student-1", "course-1", "COMPLETED"))))));
            // Stand-in de coordinador y watchdogs: una tarea periodica que debe seguir corriendo.
            final CountDownLatch otherTaskRuns = new CountDownLatch(2);

            scheduler.schedule(relay::relayPendingMessages, Instant.now());
            assertThat(relayInsideKafka.await(2, TimeUnit.SECONDS)).as("el relay quedo dentro de Kafka").isTrue();
            scheduler.scheduleWithFixedDelay(otherTaskRuns::countDown, Duration.ofMillis(10));

            try {
                assertThat(otherTaskRuns.await(2, TimeUnit.SECONDS))
                        .as("la tarea periodica corre mientras el relay sigue bloqueado")
                        .isTrue();
            } finally {
                release.countDown();
            }
        });
    }

    @Test
    @DisplayName("el productor Kafka acota el bloqueo del send al confirm-timeout")
    void producerBoundsTheBlockingTimeToTheConfirmTimeout() {
        final long confirmTimeoutMs = Long.parseLong(
                load().getProperty("app.kafka.publisher.confirm-timeout-ms"));

        kafkaRunner.run(context -> {
            assertThat(context).hasNotFailed();
            final ProducerFactory<?, ?> factory = context.getBean(ProducerFactory.class);
            final Map<String, Object> props = ((DefaultKafkaProducerFactory<?, ?>) factory)
                    .getConfigurationProperties();

            assertThat(Long.parseLong(props.get("max.block.ms").toString())).isLessThanOrEqualTo(confirmTimeoutMs);
            final long delivery = Long.parseLong(props.get("delivery.timeout.ms").toString());
            // Estrictamente menor: el productor se rinde antes de que el relay deje de esperar.
            assertThat(delivery).isLessThan(confirmTimeoutMs);
            // Kafka exige delivery.timeout.ms >= linger.ms (0 por defecto) + request.timeout.ms; si no, no arranca.
            assertThat(delivery).isGreaterThanOrEqualTo(Long.parseLong(props.get("request.timeout.ms").toString()));
        });
    }

    private static void awaitQuietly(final CountDownLatch latch) {
        try {
            latch.await(10, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static String[] mainProperties(final String prefix) {
        return load().stringPropertyNames().stream()
                .filter(name -> name.startsWith(prefix))
                .map(name -> name + "=" + load().getProperty(name))
                .collect(Collectors.toList())
                .toArray(String[]::new);
    }

    private static Properties load() {
        final Properties properties = new Properties();
        try (Reader reader = Files.newBufferedReader(MAIN_PROPERTIES, StandardCharsets.UTF_8)) {
            properties.load(reader);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        return properties;
    }
}
