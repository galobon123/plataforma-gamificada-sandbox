package demo;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * Fixture application of the Spring runner integration test. It is deliberately small: the test proves that the
 * runner compiles a Spring project and boots it inside the JVM of the suite, not that Spring works.
 */
@SpringBootApplication
public class Application {

    public static void main(String[] args) {
        SpringApplication.run(Application.class, args);
    }
}
