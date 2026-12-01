package ar.edu.utn.frc.tup.p4.shared.config;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Prueba de punta a punta (issue #107): con {@code management.server.port}
 * distinto de {@code server.port}, {@code /actuator/**} deja de estar
 * mapeado en el puerto de negocio y solo responde en el de management.
 *
 * <p>Fuerza la separacion real con {@code management.server.port=0}
 * (puerto efimero), que tiene mayor precedencia que el
 * {@code management.server.port=${server.port}} del perfil test — ese
 * override existe solo para no romper los tests de HU-09 basados en
 * MockMvc, que comparten el WebApplicationContext de negocio.</p>
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@TestPropertySource(properties = "management.server.port=0")
class ManagementPortSeparationIntegrationTest {

    @LocalServerPort
    private int businessPort;

    @Value("${local.management.port}")
    private int managementPort;

    private final HttpClient client = HttpClient.newHttpClient();

    @Test
    void actuatorIsUnmappedOnTheBusinessPort() throws Exception {
        final HttpResponse<String> response = get(businessPort, "/actuator/health/liveness");

        assertThat(response.statusCode()).isEqualTo(404);
    }

    @Test
    void actuatorHealthRespondsOnTheManagementPort() throws Exception {
        // liveness, no readiness: no depende de que RabbitMQ/Kafka esten arriba en este entorno.
        final HttpResponse<String> response = get(managementPort, "/actuator/health/liveness");

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).contains("\"status\"");
    }

    @Test
    void prometheusIsExposedOnTheManagementPort() throws Exception {
        final HttpResponse<String> response = get(managementPort, "/actuator/prometheus");

        assertThat(response.statusCode()).isEqualTo(200);
    }

    private HttpResponse<String> get(final int port, final String path) throws Exception {
        final HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:" + port + path))
                .GET()
                .build();
        return client.send(request, HttpResponse.BodyHandlers.ofString());
    }
}
