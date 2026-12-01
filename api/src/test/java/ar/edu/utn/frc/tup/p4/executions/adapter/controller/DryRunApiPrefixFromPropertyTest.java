package ar.edu.utn.frc.tup.p4.executions.adapter.controller;

import ar.edu.utn.frc.tup.p4.TestOrganizationIds;

import ar.edu.utn.frc.tup.p4.authz.ActiveOrganizationGuard;
import ar.edu.utn.frc.tup.p4.authz.OrganizationRequestFilter;
import ar.edu.utn.frc.tup.p4.executions.domain.ChallengeRef;
import ar.edu.utn.frc.tup.p4.executions.domain.DraftConfigCheck;
import ar.edu.utn.frc.tup.p4.executions.domain.DryRunDraft;
import ar.edu.utn.frc.tup.p4.executions.domain.DryRunView;
import ar.edu.utn.frc.tup.p4.executions.domain.port.ChallengeDryRunStorage;
import ar.edu.utn.frc.tup.p4.executions.domain.port.DraftConfigChecker;
import ar.edu.utn.frc.tup.p4.executions.domain.port.DryRunRegistry;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Proves the dry-run route comes from {@code app.api.private-path} (HU-9.2-T3):
 * the endpoint answers under the overridden prefix. The checker and the
 * registry are replaced, so the test needs no catalog and no PostgreSQL.
 */
@SpringBootTest
@ActiveProfiles("test")
@TestPropertySource(properties = "app.api.private-path=/custom/prefix")
@Import(DryRunApiPrefixFromPropertyTest.FakePorts.class)
class DryRunApiPrefixFromPropertyTest {

    private static final String SHA_40 = "3f9a1c2e4b5d6f708192a3b4c5d6e7f809102132";
    private static final String TEACHER_ID = "22222222-2222-4222-8222-222222222222";

    /** The last draft the fake registry received. */
    private static final AtomicReference<DryRunDraft> INSERTED = new AtomicReference<>();

    @Autowired
    private WebApplicationContext webApplicationContext;

    @Autowired
    private OrganizationRequestFilter organizationModeRequestFilter;

    /** The test has no database, so the organization is declared active without consulting one. */
    @MockitoBean
    private ActiveOrganizationGuard activeOrganizationGuard;

    @Autowired
    private ObjectMapper objectMapper;

    private MockMvc mockMvc;

    @BeforeEach
    void setUpMockMvc() {
        INSERTED.set(null);
        this.mockMvc = MockMvcBuilders.webAppContextSetup(this.webApplicationContext)
                .addFilters(organizationModeRequestFilter)
                .apply(SecurityMockMvcConfigurers.springSecurity())
                .build();
    }

    @Test
    void dryRunAnswersUnderTheConfiguredPrefix() throws Exception {
        final String body = objectMapper.writeValueAsString(Map.of(
                "grading_config", "schemaVersion: 1",
                "source", Map.of("repo", "docente/solucion", "sha", SHA_40),
                "tests", Map.of("repo", "docente/tests", "sha", SHA_40, "path", "challenges/ej1")));

        mockMvc.perform(post("/custom/prefix/executions/dry-run")
                        .header("X-Principal-Type", "user")
                        .header("X-User-Id", TEACHER_ID)
                        .header("X-Organization-Id", TestOrganizationIds.ORGANIZATION_ID.toString())
                        .header("X-User-Roles", "PROFESSOR")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.status").value("QUEUED"));

        assertThat(INSERTED.get()).isNotNull();
        assertThat(INSERTED.get().requestedBy()).isEqualTo(TEACHER_ID);
    }

    /** HU-9.2-T6: the dry-run's own 404, not ROUTE_NOT_FOUND, proves the GET is mapped. */
    @Test
    void dryRunGetAnswersUnderTheConfiguredPrefix() throws Exception {
        mockMvc.perform(get("/custom/prefix/executions/dry-run/{id}", UUID.randomUUID())
                        .header("X-Principal-Type", "user")
                        .header("X-User-Id", TEACHER_ID)
                        .header("X-Organization-Id", TestOrganizationIds.ORGANIZATION_ID.toString())
                        .header("X-User-Roles", "PROFESSOR"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("SANDBOX_DRY_RUN_NOT_FOUND"));
    }

    /** Replaces external ports with fakes that always accept. */
    @TestConfiguration
    static class FakePorts {

        @Bean
        @Primary
        DraftConfigChecker acceptingChecker() {
            return config -> DraftConfigCheck.ok("java21-junit");
        }

        @Bean
        @Primary
        DryRunRegistry recordingRegistry() {
            return new DryRunRegistry() {
                @Override
                public void insertPending(final DryRunDraft draft) {
                    INSERTED.set(draft);
                }

                @Override
                public Optional<DryRunView> findById(final UUID dryRunId, final UUID organizationId) {
                    return Optional.empty();
                }
            };
        }

        @Bean
        @Primary
        ChallengeDryRunStorage acceptingLimitStorage() {
            return new AcceptingLimitStorage();
        }
    }

    /** In-memory limit storage that has no previous jobs. */
    private static final class AcceptingLimitStorage implements ChallengeDryRunStorage {

        @Override
        public void acquireChallengeLock(final ChallengeRef challenge, final UUID organizationId) {
            // No coordination is needed in this isolated single-request test.
        }

        @Override
        public long countInFlight(final ChallengeRef challenge, final UUID organizationId) {
            return 0;
        }

        @Override
        public long countInWindow(final ChallengeRef challenge, final Instant windowStart, final UUID organizationId) {
            return 0;
        }

        @Override
        public Optional<Instant> findOldestInWindow(final ChallengeRef challenge, final Instant windowStart,
                                                    final UUID organizationId) {
            return Optional.empty();
        }
    }
}
