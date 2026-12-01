package ar.edu.utn.frc.tup.p4.sqlops;

import ar.edu.utn.frc.tup.p4.agent.run.DockerEngine;
import ar.edu.utn.frc.tup.p4.agent.run.LocalSqlImages;
import ar.edu.utn.frc.tup.p4.agent.run.SqlContainerExecutor;
import ar.edu.utn.frc.tup.p4.sqlops.usecase.SqlOperationService;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.test.context.ActiveProfiles;
import static org.assertj.core.api.Assertions.assertThat;

/** Local cross-repository harness: real HTTP, durable queue, worker and isolated image. */
@EnabledIfSystemProperty(named = "sandbox.sql.server", matches = "true")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "server.address=127.0.0.1", "app.sql.enabled=true", "app.sql.worker-enabled=true",
        "app.sql.image=fixture/sql@sha256:aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
        "app.sql.allowed-clients=sql-it-practical", "spring.sql.init.mode=always",
        "spring.sql.init.schema-locations=classpath:sql-operations-h2.sql",
        "spring.datasource.url=jdbc:h2:mem:sql_cross_repository;DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=FALSE"
})
@ActiveProfiles("test")
@Import(SqlLocalServerTest.LocalRunner.class)
class SqlLocalServerTest {
    @LocalServerPort private int port;
    @Autowired private SqlOperationService operations;

    @TestConfiguration
    static class LocalRunner {
        @Bean
        @Primary
        SqlContainerExecutor localSqlExecutor(DockerEngine engine) {
            return LocalSqlImages.executor(engine);
        }
    }

    @Test
    @Timeout(360)
    void servesTheRealPracticalClientUntilTheHarnessStops() throws Exception {
        Path handshake = Path.of(System.getProperty("sandbox.sql.port.file"));
        Path stop = Path.of(handshake + ".stop");
        long start = System.nanoTime();
        while (!operations.available() && System.nanoTime() - start < Duration.ofSeconds(30).toNanos()) {
            Thread.sleep(100);
        }
        assertThat(operations.available()).isTrue();
        Files.writeString(handshake, Integer.toString(port));
        while (!Files.exists(stop) && System.nanoTime() - start < Duration.ofMinutes(5).toNanos()) {
            Thread.sleep(100);
        }
        assertThat(stop).exists();
    }
}
