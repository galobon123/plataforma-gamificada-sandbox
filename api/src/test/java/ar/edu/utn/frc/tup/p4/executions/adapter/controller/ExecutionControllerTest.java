package ar.edu.utn.frc.tup.p4.executions.adapter.controller;

import ar.edu.utn.frc.tup.p4.TestOrganizationIds;

import ar.edu.utn.frc.tup.p4.executions.adapter.persistence.ExecutionEntity;
import ar.edu.utn.frc.tup.p4.executions.adapter.persistence.SpringDataExecutionRepository;
import ar.edu.utn.frc.tup.p4.executions.domain.Execution;
import ar.edu.utn.frc.tup.p4.executions.domain.ExecutionStatus;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import ar.edu.utn.frc.tup.p4.security.TestServiceIdentity;
import org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.util.UUID;

import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@ActiveProfiles("test")
class ExecutionControllerTest {

    @Autowired
    private WebApplicationContext webApplicationContext;

    @Autowired
    private SpringDataExecutionRepository springDataRepository;

    private MockMvc mockMvc;

    @BeforeEach
    void setUpMockMvc() {
        this.mockMvc = MockMvcBuilders.webAppContextSetup(this.webApplicationContext)
                .apply(SecurityMockMvcConfigurers.springSecurity())
                .defaultRequest(TestServiceIdentity.withServiceIdentity(get("/")))
                .build();
    }

    @Test
    void getReturnsQueuedExecutionWithoutResult() throws Exception {
        final ExecutionEntity entity = save("submission-c:1", ExecutionStatus.QUEUED, null, null);

        mockMvc.perform(get("/api/sandbox/executions/{id}", entity.getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("QUEUED"))
                .andExpect(jsonPath("$.result").doesNotExist());
    }

    @Test
    void getReturnsTerminalExecutionWithRawResult() throws Exception {
        final ExecutionEntity entity = save("submission-d:1", ExecutionStatus.COMPLETED, "hello", 0);

        mockMvc.perform(get("/api/sandbox/executions/{id}", entity.getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("COMPLETED"))
                .andExpect(jsonPath("$.result.stdout").value("hello"))
                .andExpect(jsonPath("$.result.exit_code").value(0));
    }

    /**
     * T-08-09 (HU-08 CA1): un código distinto de cero no convierte la ejecución en un fallo;
     * el estado técnico sigue siendo COMPLETED y el código sale tal como se guardó.
     */
    @Test
    void getReturnsANonZeroToolExitCodeRawNextToACompletedStatus() throws Exception {
        final ExecutionEntity entity = save("submission-e:1", ExecutionStatus.COMPLETED, "", 254);

        mockMvc.perform(get("/api/sandbox/executions/{id}", entity.getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("COMPLETED"))
                .andExpect(jsonPath("$.result.exit_code").value(254));
    }

    /** T-08-09 (HU-08 CA1): si la herramienta no llegó a correr, exitCode viaja como null explícito, no omitido. */
    @Test
    void getReturnsAnExplicitNullExitCodeWhenTheToolNeverRan() throws Exception {
        final ExecutionEntity entity = save("submission-f:1", ExecutionStatus.INTERNAL_ERROR, "", null);

        mockMvc.perform(get("/api/sandbox/executions/{id}", entity.getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("INTERNAL_ERROR"))
                .andExpect(jsonPath("$.result.exit_code").hasJsonPath())
                .andExpect(jsonPath("$.result.exit_code").value(nullValue()));
    }

    @Test
    void getRespondsWithProblemJsonWhenExecutionDoesNotExist() throws Exception {
        mockMvc.perform(get("/api/sandbox/executions/{id}", UUID.randomUUID()))
                .andExpect(status().isNotFound())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("SANDBOX_EXECUTION_NOT_FOUND"));
    }

    private ExecutionEntity save(final String idempotencyKey, final ExecutionStatus status,
                                  final String stdout, final Integer exitCode) {
        final Execution execution = Execution.createForSource(
                idempotencyKey,
                "java21-junit",
                "student-1",
                "course-1",
                TestOrganizationIds.ORGANIZATION_ID,
                "fingerprint"
        );
        final ExecutionEntity entity = ExecutionEntity.fromDomain(execution);
        entity.setStatus(status.name());
        entity.setStdout(stdout);
        entity.setToolExitCode(exitCode);
        return springDataRepository.save(entity);
    }
}
