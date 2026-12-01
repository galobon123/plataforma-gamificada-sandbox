package ar.edu.utn.frc.tup.p4.executions.adapter.health;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.env.Environment;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * CA5 de HU-09 (T-09-02), lado UP: readiness reporta el catálogo de
 * perfiles como componente propio, UP y con sus details visibles
 * (conteo e ids).
 *
 * <p>Corre sobre el H2 del perfil test, como {@code ApplicationTests}:
 * el chequeo de db valida la conexión, no el schema de ejecuciones.
 * La definición del grupo llega del application.properties real; el
 * assert del {@link Environment} defiende el wiring de la property
 * contra el shadowing de configs (lección del PR #32).</p>
 */
@SpringBootTest
@ActiveProfiles("test")
class ProfileCatalogHealthIntegrationTest {

    @Autowired
    private WebApplicationContext webApplicationContext;

    @Autowired
    private Environment environment;

    private MockMvc mockMvc;

    @DynamicPropertySource
    static void serviceProperties(DynamicPropertyRegistry registry) {
        // Relay silenciado: que no ensucie el test con reintentos.
        registry.add("app.outbox.relay.fixed-delay-ms", () -> "600000");
    }

    @BeforeEach
    void setUpMockMvc() {
        this.mockMvc = MockMvcBuilders.webAppContextSetup(this.webApplicationContext).build();
    }

    @Test
    void readinessIncludesTheProfileCatalogComponentWithItsDetails() throws Exception {
        assertThat(environment.getProperty("management.endpoint.health.group.readiness.include"))
                .contains("profileCatalog");

        mockMvc.perform(get("/actuator/health/readiness"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"))
                .andExpect(jsonPath("$.components.db.status").value("UP"))
                .andExpect(jsonPath("$.components.profileCatalog.status").value("UP"))
                .andExpect(jsonPath("$.components.profileCatalog.details.count").value(4))
                .andExpect(jsonPath("$.components.profileCatalog.details.profiles[0]")
                        .value("dotnet10-mstest"))
                .andExpect(jsonPath("$.components.profileCatalog.details.profiles[1]")
                        .value("java21-junit"))
                .andExpect(jsonPath("$.components.profileCatalog.details.profiles[2]")
                        .value("java21-spring"))
                .andExpect(jsonPath("$.components.profileCatalog.details.profiles[3]")
                        .value("node22-vitest"))
                .andExpect(jsonPath("$.components.profileCatalog.details.truncated").value(false));

        mockMvc.perform(get("/actuator/health/liveness"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"));
    }
}
