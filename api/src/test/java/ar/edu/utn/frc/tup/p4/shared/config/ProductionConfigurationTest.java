package ar.edu.utn.frc.tup.p4.shared.config;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.util.Properties;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Regression test for production configuration (issue #253 / PR #278).
 * Ensures critical production settings remain enforced.
 */
class ProductionConfigurationTest {

    @Test
    @DisplayName("application-prod.properties must disable SQL logging and enforce strict schema validation")
    void productionPropertiesEnforceProductionDefaults() throws IOException {
        Properties properties = new Properties();
        try (InputStream inputStream = getClass().getResourceAsStream("/application-prod.properties")) {
            assertThat(inputStream)
                    .as("application-prod.properties must exist on the classpath")
                    .isNotNull();
            properties.load(inputStream);
        }

        assertThat(properties.getProperty("spring.jpa.show-sql"))
                .as("SQL logging must be disabled in production to protect sensitive data and logs")
                .isEqualTo("false");

        assertThat(properties.getProperty("spring.jpa.hibernate.ddl-auto"))
                .as("Hibernate DDL auto must be validate in production")
                .isEqualTo("validate");

        assertThat(properties.getProperty("spring.sql.init.mode"))
                .as("SQL initialization script execution must be disabled in production")
                .isEqualTo("never");
    }
}
