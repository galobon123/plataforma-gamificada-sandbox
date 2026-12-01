package hidden;

import demo.Application;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The hidden suite of the Spring runner integration test: it boots the student application inside this JVM and calls it
 * over loopback, which is the shape the runner is built for.
 */
@SpringBootTest(classes = Application.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class GreetingTest {

    @LocalServerPort
    private int port;

    @Test
    void greetsTheNameTheCallerSends() throws Exception {
        HttpClient client = HttpClient.newHttpClient();
        HttpRequest request = HttpRequest.newBuilder(
                URI.create("http://127.0.0.1:" + port + "/greet?name=Ada")).GET().build();
        HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());

        assertEquals(200, response.statusCode());
        assertTrue(response.body().contains("Hello, Ada!"), response.body());
    }

    @Test
    void readsTheProjectPropertiesFromTheClasspath() throws Exception {
        java.util.Properties properties = new java.util.Properties();
        try (var in = new org.springframework.core.io.ClassPathResource("application.properties").getInputStream()) {
            properties.load(in);
        }
        assertEquals("spring-runner-fixture", properties.getProperty("spring.application.name"));
    }
}
