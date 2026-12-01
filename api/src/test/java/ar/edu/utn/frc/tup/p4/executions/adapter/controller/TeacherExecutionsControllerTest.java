package ar.edu.utn.frc.tup.p4.executions.adapter.controller;

import ar.edu.utn.frc.tup.p4.executions.domain.ExecutionSearchCriteria;
import ar.edu.utn.frc.tup.p4.executions.domain.ExecutionStatus;
import ar.edu.utn.frc.tup.p4.shared.errors.GlobalExceptionHandler;
import ar.edu.utn.frc.tup.p4.shared.errors.TestProblems;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.validation.beanvalidation.LocalValidatorFactoryBean;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.is;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class TeacherExecutionsControllerTest {

    private static final String ENDPOINT = "/api/sandbox/admin/executions";
    private static final String REPO = "utn-tpi/tests";
    private static final String PATH = "tp1/grading.yml";

    private ListTeacherExecutionsQuery query;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        query = mock(ListTeacherExecutionsQuery.class);
        final LocalValidatorFactoryBean validator = new LocalValidatorFactoryBean();
        validator.afterPropertiesSet();
        mockMvc = MockMvcBuilders.standaloneSetup(new TeacherExecutionsController(query))
                .setControllerAdvice(new GlobalExceptionHandler(TestProblems.factory()))
                .addPlaceholderValue("app.api.private-path", "/api/sandbox")
                .setValidator(validator)
                .build();
    }

    @Test
    void returnsThePageWithTheDocumentedEnvelope() throws Exception {
        final TeacherExecutionResponse row = new TeacherExecutionResponse(UUID.randomUUID().toString(), "att-1",
                "INTERNAL_ERROR", Instant.parse("2026-10-01T10:00:00Z"), null, null, "INFRA_FAILED", 1, true);
        when(query.search(new ExecutionSearchCriteria(REPO, PATH, ExecutionStatus.INTERNAL_ERROR,
                Instant.parse("2026-10-01T00:00:00Z"), Instant.parse("2026-10-02T00:00:00Z"), "att-1"), 2, 5))
                .thenReturn(new TeacherExecutionPageResponse(List.of(row), 2, 5, 11, 3));

        mockMvc.perform(get(ENDPOINT)
                        .param("tests_repo", REPO).param("tests_path", PATH)
                        .param("status", "INTERNAL_ERROR")
                        .param("from", "2026-10-01T00:00:00Z").param("to", "2026-10-02T00:00:00Z")
                        .param("attempt_id", "att-1").param("page", "2").param("size", "5")
                        .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items", hasSize(1)))
                .andExpect(jsonPath("$.items[0].attempt_id", is("att-1")))
                .andExpect(jsonPath("$.items[0].status", is("INTERNAL_ERROR")))
                .andExpect(jsonPath("$.items[0].error_cause", is("INFRA_FAILED")))
                .andExpect(jsonPath("$.items[0].rerunnable", is(true)))
                .andExpect(jsonPath("$.items[0].completed_at").doesNotExist())
                .andExpect(jsonPath("$.page", is(2)))
                .andExpect(jsonPath("$.size", is(5)))
                .andExpect(jsonPath("$.total_elements", is(11)))
                .andExpect(jsonPath("$.total_pages", is(3)));
    }

    @Test
    void appliesTheDefaultPagingWhenOnlyTheChallengeIsGiven() throws Exception {
        when(query.search(new ExecutionSearchCriteria(REPO, PATH, null, null, null, null), 0, 20))
                .thenReturn(new TeacherExecutionPageResponse(List.of(), 0, 20, 0, 0));

        mockMvc.perform(get(ENDPOINT).param("tests_repo", REPO).param("tests_path", PATH))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items", hasSize(0)))
                .andExpect(jsonPath("$.total_pages", is(0)));
        verify(query).search(new ExecutionSearchCriteria(REPO, PATH, null, null, null, null), 0, 20);
    }

    @Test
    void rejectsAMissingChallengeKey() throws Exception {
        mockMvc.perform(get(ENDPOINT).param("tests_path", PATH))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code", is("VALIDATION_ERROR")));
        mockMvc.perform(get(ENDPOINT).param("tests_repo", REPO))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(query);
    }

    @Test
    void rejectsAMalformedChallengeKey() throws Exception {
        mockMvc.perform(get(ENDPOINT).param("tests_repo", "not-a-repo").param("tests_path", PATH))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get(ENDPOINT).param("tests_repo", REPO).param("tests_path", "../grading.yml"))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(query);
    }

    @Test
    void rejectsBadDatesStatusAndPaging() throws Exception {
        final String[][] bad = {
            {"from", "yesterday"}, {"to", "2026-13-45"}, {"status", "DONE"},
            {"page", "-1"}, {"size", "0"}, {"size", "101"}, {"size", "many"},
        };
        for (final String[] param : bad) {
            mockMvc.perform(get(ENDPOINT).param("tests_repo", REPO).param("tests_path", PATH)
                            .param(param[0], param[1]))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code", is("VALIDATION_ERROR")));
        }
        verifyNoInteractions(query);
    }

    @Test
    void rejectsAnEmptyAttemptId() throws Exception {
        mockMvc.perform(get(ENDPOINT).param("tests_repo", REPO).param("tests_path", PATH).param("attempt_id", ""))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(query);
    }

    @Test
    void optionalFieldsAreOmittedWhenAbsent() throws Exception {
        final TeacherExecutionResponse row = new TeacherExecutionResponse(UUID.randomUUID().toString(), "att-1",
                "QUEUED", Instant.parse("2026-10-01T10:00:00Z"), null, null, null, 0, false);
        when(query.search(new ExecutionSearchCriteria(REPO, PATH, null, null, null, null), 0, 20))
                .thenReturn(new TeacherExecutionPageResponse(List.of(row), 0, 20, 1, 1));

        mockMvc.perform(get(ENDPOINT).param("tests_repo", REPO).param("tests_path", PATH))
                .andExpect(jsonPath("$.items[0].error_cause").doesNotExist())
                .andExpect(jsonPath("$.items[0].duration_ms").doesNotExist())
                .andExpect(jsonPath("$.items[0].rerunnable", is(false)))
                .andExpect(jsonPath("$.items[0].completed_at").doesNotExist());
    }
}
