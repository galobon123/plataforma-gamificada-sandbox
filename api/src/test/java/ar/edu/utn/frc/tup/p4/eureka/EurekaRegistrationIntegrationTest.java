package ar.edu.utn.frc.tup.p4.eureka;

import ar.edu.utn.frc.tup.p4.shared.config.ReadinessEurekaHealthCheckHandler;
import ar.edu.utn.frc.tup.p4.executions.domain.port.ProfileCatalog;
import com.netflix.appinfo.ApplicationInfoManager;
import com.netflix.appinfo.HealthCheckHandler;
import com.netflix.appinfo.InstanceInfo.InstanceStatus;
import com.netflix.discovery.EurekaClient;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.cloud.netflix.eureka.EurekaClientConfigBean;
import org.springframework.cloud.netflix.eureka.EurekaInstanceConfigBean;
import org.springframework.cloud.netflix.eureka.serviceregistry.EurekaAutoServiceRegistration;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/**
 * Criterio de aceptacion:
 * Con EUREKA_URL apuntando a un Eureka en ejecucion, SANDBOX-SERVICE se registra
 * con su nombre de aplicacion correcto (sandbox-service / SANDBOX-SERVICE),
 * prefer-ip-address=true y publicando readiness probes.
 */
@SpringBootTest
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class EurekaRegistrationIntegrationTest {

    private static final Duration REGISTRATION_TIMEOUT = Duration.ofSeconds(10);

    private static HttpServer mockEurekaServer;
    private static final List<String> REQUEST_METHODS = new CopyOnWriteArrayList<>();
    private static final List<String> REQUEST_PATHS = new CopyOnWriteArrayList<>();
    private static final List<String> REQUEST_BODIES = new CopyOnWriteArrayList<>();

    @Autowired
    private ApplicationContext applicationContext;

    @Autowired
    private EurekaInstanceConfigBean instanceConfig;

    @Autowired
    private EurekaClientConfigBean clientConfig;

    @Autowired
    private HealthCheckHandler healthCheckHandler;

    @Autowired
    private ApplicationInfoManager applicationInfoManager;

    @Autowired
    private MutableProfileCatalog profileCatalog;

    @Autowired(required = false)
    private EurekaAutoServiceRegistration autoServiceRegistration;

    @Autowired(required = false)
    private EurekaClient eurekaClient;

    @BeforeAll
    static void startMockEureka() throws Exception {
        mockEurekaServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        mockEurekaServer.createContext("/eureka", exchange -> {
            REQUEST_METHODS.add(exchange.getRequestMethod());
            REQUEST_PATHS.add(exchange.getRequestURI().toString());
            try (InputStream is = exchange.getRequestBody()) {
                ByteArrayOutputStream baos = new ByteArrayOutputStream();
                is.transferTo(baos);
                REQUEST_BODIES.add(baos.toString(StandardCharsets.UTF_8));
            }
            if ("GET".equalsIgnoreCase(exchange.getRequestMethod())) {
                byte[] emptyApps = ("{\"applications\":{\"application\":[]}}").getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, emptyApps.length);
                exchange.getResponseBody().write(emptyApps);
            } else {
                exchange.sendResponseHeaders(204, -1);
            }
            exchange.close();
        });
        mockEurekaServer.start();
    }

    @AfterEach
    void tearDown() {
        if (autoServiceRegistration != null) {
            autoServiceRegistration.stop();
        }
        if (eurekaClient != null) {
            eurekaClient.shutdown();
        }
    }

    @AfterAll
    static void stopMockEureka() {
        if (mockEurekaServer != null) {
            mockEurekaServer.stop(0);
        }
    }

    @DynamicPropertySource
    static void dynamicProperties(DynamicPropertyRegistry registry) {
        int port = mockEurekaServer.getAddress().getPort();
        registry.add("eureka.client.enabled", () -> "true");
        registry.add("eureka.client.service-url.defaultZone",
                () -> "http://127.0.0.1:" + port + "/eureka/");
        registry.add("eureka.client.register-with-eureka", () -> "true");
        registry.add("eureka.client.fetch-registry", () -> "false");
        registry.add("eureka.client.healthcheck.enabled", () -> "true");
        registry.add("eureka.client.instance-info-replication-interval-seconds", () -> "1");
        registry.add("eureka.client.initial-instance-info-replication-interval-seconds", () -> "1");
        registry.add("eureka.instance.prefer-ip-address", () -> "true");
        registry.add("app.outbox.relay.fixed-delay-ms", () -> "600000");
    }

    @Test
    void neverRegistersUpBeforeReadinessAndTransitionsToUpWhenReady() {
        assertThat(instanceConfig.getAppname()).isEqualTo("sandbox-service");
        assertThat(instanceConfig.isPreferIpAddress()).isTrue();
        assertThat(instanceConfig.getInitialStatus()).isEqualTo(InstanceStatus.STARTING);
        assertThat(instanceConfig.getHealthCheckUrlPath()).isEqualTo("/actuator/health/readiness");
        assertThat(clientConfig.isRegisterWithEureka()).isTrue();
        assertThat(clientConfig.isFetchRegistry()).isFalse();
        assertThat(healthCheckHandler).isInstanceOf(ReadinessEurekaHealthCheckHandler.class);
        assertThat(healthCheckHandler.getStatus(InstanceStatus.STARTING)).isEqualTo(InstanceStatus.DOWN);

        assertThat(applicationContext.containsBean("eurekaHealthCheckHandler")).isTrue();
        await().atMost(REGISTRATION_TIMEOUT).untilAsserted(() -> {
            assertThat(REQUEST_METHODS).contains("POST");
            assertThat(REQUEST_PATHS).anyMatch(path -> path.startsWith("/eureka/apps/SANDBOX-SERVICE"));
            assertThat(REQUEST_BODIES).anyMatch(body -> containsRegistration(body, "DOWN"));
        });
        assertThat(hasPublishedStatus("UP")).isFalse();

        profileCatalog.markReady();

        await().atMost(REGISTRATION_TIMEOUT).untilAsserted(() -> {
            assertThat(healthCheckHandler.getStatus(InstanceStatus.DOWN)).isEqualTo(InstanceStatus.UP);
            assertThat(applicationInfoManager.getInfo().getStatus()).isEqualTo(InstanceStatus.UP);
            assertThat(hasPublishedStatus("UP")).isTrue();
        });
    }

    private static boolean containsRegistration(final String requestBody, final String status) {
        String normalized = requestBody.replaceAll("\\s", "").toUpperCase(Locale.ROOT);
        boolean hasApplication = normalized.contains("\"APP\":\"SANDBOX-SERVICE\"")
                || normalized.contains("<APP>SANDBOX-SERVICE</APP>");
        boolean hasStatus = normalized.contains("\"STATUS\":\"" + status + "\"")
                || normalized.contains("<STATUS>" + status + "</STATUS>");
        return hasApplication && hasStatus;
    }

    private static boolean hasPublishedStatus(final String status) {
        String upperStatus = status.toUpperCase(Locale.ROOT);
        boolean registration = REQUEST_BODIES.stream()
                .anyMatch(body -> containsRegistration(body, upperStatus));
        boolean statusUpdate = REQUEST_PATHS.stream()
                .map(path -> path.toUpperCase(Locale.ROOT))
                .anyMatch(path -> path.contains("/STATUS")
                        && (path.contains("VALUE=" + upperStatus) || path.contains("STATUS=" + upperStatus)));
        return registration || statusUpdate;
    }

    /**
     * Catálogo controlable para mantener readiness en DOWN durante el registro inicial.
     */
    @TestConfiguration
    static class MutableCatalogConfiguration {

        @Bean
        @Primary
        MutableProfileCatalog mutableProfileCatalog() {
            return new MutableProfileCatalog();
        }
    }

    private static final class MutableProfileCatalog implements ProfileCatalog {

        private static final String PROFILE_ID = "java21-junit";

        private final AtomicBoolean ready = new AtomicBoolean();

        void markReady() {
            ready.set(true);
        }

        @Override
        public boolean supports(final String profileId) {
            return ready.get() && PROFILE_ID.equals(profileId);
        }

        @Override
        public Set<String> supportedProfiles() {
            return ready.get() ? Set.of(PROFILE_ID) : Set.of();
        }
    }
}
