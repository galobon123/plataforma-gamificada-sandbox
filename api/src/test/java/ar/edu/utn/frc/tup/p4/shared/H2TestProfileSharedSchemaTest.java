package ar.edu.utn.frc.tup.p4.shared;

import ar.edu.utn.frc.tup.p4.Application;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import static org.assertj.core.api.Assertions.assertThatCode;

/**
 * Issue #609: every H2 test context shares the in-memory database "test".
 * With Hibernate's create-drop default, closing any context (for example when
 * the Spring test cache evicts it) dropped the tables out from under the
 * contexts still in use. A closed context must leave the schema intact.
 */
@SpringBootTest
@ActiveProfiles("test")
class H2TestProfileSharedSchemaTest {

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    void closingAnotherContextOfTheTestProfileKeepsTheSharedSchema() {
        // The test resources set spring.profiles.active=dev, which would send the
        // second context to another H2 database; the command line argument wins.
        ConfigurableApplicationContext other = new SpringApplicationBuilder(Application.class)
                .web(WebApplicationType.SERVLET)
                .properties("server.port=0", "management.server.port=0")
                .run("--spring.profiles.active=test");
        other.close();

        assertThatCode(() -> jdbcTemplate.queryForObject("SELECT COUNT(*) FROM executions", Long.class))
                .doesNotThrowAnyException();
    }
}
