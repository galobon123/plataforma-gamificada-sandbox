package ar.edu.utn.frc.tup.p4.executions.adapter.health;

import ar.edu.utn.frc.tup.p4.executions.domain.port.ProfileCatalog;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.util.Set;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * CA5 de HU-09 (T-09-02), lado DOWN: con el catálogo de perfiles
 * vacío la instancia no puede validar entregas, así que readiness
 * pasa a DOWN con 503 y motivo visible, mientras liveness sigue UP
 * y db sigue UP (problema de configuración, no de proceso).
 *
 * <p>El catálogo vacío se inyecta con una {@code @TestConfiguration}
 * + {@code @Primary} porque el repo no usa {@code @MockBean}.</p>
 */
@SpringBootTest
@ActiveProfiles("test")
class ReadinessDownWhenCatalogEmptyIntegrationTest {

    @Autowired
    private WebApplicationContext webApplicationContext;

    private MockMvc mockMvc;

    @DynamicPropertySource
    static void serviceProperties(DynamicPropertyRegistry registry) {
        registry.add("app.outbox.relay.fixed-delay-ms", () -> "600000");
    }

    @BeforeEach
    void setUpMockMvc() {
        this.mockMvc = MockMvcBuilders.webAppContextSetup(this.webApplicationContext).build();
    }

    @Test
    void readinessGoesDownWithAReasonWhenTheCatalogIsEmpty() throws Exception {
        mockMvc.perform(get("/actuator/health/readiness"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.status").value("DOWN"))
                .andExpect(jsonPath("$.components.db.status").value("UP"))
                .andExpect(jsonPath("$.components.profileCatalog.status").value("DOWN"))
                .andExpect(jsonPath("$.components.profileCatalog.details.reason")
                        .value("el catálogo de perfiles está vacío"))
                .andExpect(jsonPath("$.components.profileCatalog.details.count").value(0));

        mockMvc.perform(get("/actuator/health/liveness"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"));
    }

    /**
     * Reemplaza el catálogo real por uno vacío: simula la regresión
     * que T-09-02 debe detectar (un catálogo configurado en vacío).
     */
    @TestConfiguration
    static class EmptyCatalogConfiguration {

        @Bean
        @Primary
        ProfileCatalog emptyCatalog() {
            return new EmptyCatalog();
        }
    }

    private static final class EmptyCatalog implements ProfileCatalog {

        @Override
        public boolean supports(String profileId) {
            return false;
        }

        @Override
        public Set<String> supportedProfiles() {
            return Set.of();
        }
    }
}
